package io.kharcha.nativeapp.ui.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.kharcha.logic.Money
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors

/**
 * Shared visual primitives for every screen.
 *
 * The goal is a calmer, more expressive hierarchy than the upstream reference
 * app: one card language, one money style, one section header, one empty state,
 * one press feedback. Screens should compose these instead of re-inventing
 * paddings/colours so the whole port feels like one product.
 */

/**
 * Subtle press feedback (0.97 scale) for tappable cards and pills.
 *
 * Pass the same [interactionSource] the component's clickable uses, otherwise
 * the press state is never observed and nothing animates.
 */
@Composable
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
): Modifier {
    if (!enabled) return this
    val pressed by interactionSource.collectIsPressedAsState()
    val reducedMotion = rememberReducedMotion()
    val scale = animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = if (reducedMotion) {
            snap()
        } else {
            spring(
                dampingRatio = 0.7f,
                stiffness = Spring.StiffnessMediumLow,
            )
        },
        label = "pressScale",
    )
    return this
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

/** Surface card: 22dp radius, hairline border, 16dp padding. */
@Composable
fun KharchaCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = contentColorFor(containerColor),
    contentPadding: androidx.compose.foundation.layout.PaddingValues =
        androidx.compose.foundation.layout.PaddingValues(16.dp),
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val extra = LocalKharchaExtraColors.current
    val interaction = remember { MutableInteractionSource() }
    val haptics = rememberKharchaHaptics()
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier
                        .pressScale(interactionSource = interaction)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Button,
                            onClick = {
                                haptics.perform(KharchaHaptic.ButtonPress)
                                onClick()
                            },
                        )
                } else {
                    Modifier
                },
            ),
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        contentColor = contentColor,
        border = androidx.compose.foundation.BorderStroke(1.dp, extra.hairline),
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/** Uppercase section label with an optional count and trailing action. */
@Composable
fun KharchaSectionHeader(
    title: String,
    count: Int? = null,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            Text(
                text = "$count",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
        }
        trailing?.invoke()
    }
}

/**
 * Money text with one masking boundary: stealth hides every figure here, so a
 * screen can never leak an amount through a forgotten branch. Negative values
 * are signed; income can be shown with a leading plus.
 */
@Composable
fun MoneyText(
    paise: Long,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
    showPlus: Boolean = false,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    color: Color = Color.Unspecified,
    isIncome: Boolean = false,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    softWrap: Boolean = false,
) {
    val text = when {
        stealth -> "•••••"
        else -> Money.formatPaise(paise, showPlus || isIncome)
    }
    Text(
        text = text,
        modifier = modifier,
        style = style.copy(fontFeatureSettings = "tnum"),
        color = if (isIncome) LocalKharchaExtraColors.current.income else color,
        maxLines = maxLines,
        overflow = overflow,
        softWrap = softWrap,
    )
}

/**
 * Animated numeric readout matching [MoneyText]'s tabular figures and stealth
 * contract. Slides subtly on value changes (200ms) and snaps instantly when
 * reduced motion is enabled.
 */
@Composable
fun RollingCurrencyText(
    paise: Long,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
    showPlus: Boolean = false,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    color: Color = Color.Unspecified,
    isIncome: Boolean = false,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    softWrap: Boolean = false,
) {
    val reducedMotion = rememberReducedMotion()
    val duration = KharchaMotion.durationMillis(KharchaMotion.Duration.Short, reducedMotion)
    val resolvedColor = if (isIncome) LocalKharchaExtraColors.current.income else color
    AnimatedContent(
        targetState = paise,
        transitionSpec = {
            if (reducedMotion || duration == 0) {
                fadeIn(snap()) togetherWith fadeOut(snap())
            } else {
                val dir = if (targetState >= initialState) -1 else 1
                (slideInVertically(tween(duration)) { it / 3 * -dir } + fadeIn(tween(duration)))
                    .togetherWith(
                        slideOutVertically(tween(duration)) { it / 3 * dir } + fadeOut(tween(duration)),
                    )
            }
        },
        label = "rolling_currency",
        modifier = modifier,
    ) { targetPaise ->
        MoneyText(
            paise = targetPaise,
            stealth = stealth,
            showPlus = showPlus,
            style = style,
            color = resolvedColor,
            isIncome = false,
            maxLines = maxLines,
            overflow = overflow,
            softWrap = softWrap,
        )
    }
}

/** Thin rounded progress track used by goals, challenges and budgets. */
@Composable
fun KharchaProgressBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val clamped = fraction.coerceIn(0f, 1f)
    val reducedMotion = rememberReducedMotion()
    val animated = animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(
            durationMillis = KharchaMotion.durationMillis(
                KharchaMotion.Duration.Long,
                reducedMotion,
            ),
            easing = KharchaMotion.Easing.Decelerate.composeEasing,
        ),
        label = "progress",
    )
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .drawBehind {
                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(color = trackColor, cornerRadius = radius)
                val fillWidth = size.width * animated.value
                if (fillWidth > 0f) {
                    drawRoundRect(
                        color = color,
                        size = Size(fillWidth, size.height),
                        cornerRadius = radius,
                    )
                }
            },
    )
}

/** Pill chip, selectable or action. */
@Composable
fun KharchaPill(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    selectable: Boolean = false,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val haptics = rememberKharchaHaptics()
    val active = enabled && onClick != null
    val bg = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surface
    }
    val fg = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
        selected -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val extra = LocalKharchaExtraColors.current
    val semantics = when {
        onClick == null -> Modifier
        !enabled -> Modifier.semantics { disabled() }
        selectable -> Modifier.selectable(
            selected = selected,
            interactionSource = interaction,
            indication = LocalIndication.current,
            role = Role.Tab,
            onClick = {
                haptics.perform(KharchaHaptic.TabSwitch)
                onClick()
            },
        )
        // Action pills are buttons; only tab-like filters are announced as tabs.
        else -> Modifier.clickable(
            interactionSource = interaction,
            indication = null,
            role = Role.Button,
            onClick = {
                haptics.perform(KharchaHaptic.ButtonPress)
                onClick()
            },
        )
    }
    Box(
        modifier = modifier
            .then(if (active) Modifier.pressScale(interactionSource = interaction) else Modifier)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, if (selected && enabled) Color.Transparent else extra.hairline, RoundedCornerShape(12.dp))
            .then(semantics)
            .sizeIn(minHeight = if (onClick != null) 48.dp else 32.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Centered empty state with an optional action. */
@Composable
fun KharchaEmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(8.dp))
            KharchaPill(text = actionLabel, selected = true, onClick = onAction)
        }
    }
}

/** Shimmering placeholder block for loading lists. */
@Composable
fun KharchaSkeleton(
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = 16.dp,
) {
    val reducedMotion = rememberReducedMotion()
    val alphaState = if (reducedMotion) {
        null
    } else {
        val transition = rememberInfiniteTransition(label = "skeleton")
        transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.75f,
            animationSpec = infiniteRepeatable(
                tween(
                    durationMillis = KharchaMotion.durationMillis(
                        KharchaMotion.Duration.Ambient,
                        reducedMotion = false,
                    ),
                    easing = KharchaMotion.Easing.Standard.composeEasing,
                ),
                RepeatMode.Reverse,
            ),
            label = "skeletonAlpha",
        )
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { alpha = alphaState?.value ?: 0.55f }
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

/**
 * Big-number stat tile: caption above, value below, optional footnote.
 *
 * [valueContent] lets callers render the figure with a richer component
 * (e.g. stealth-aware [MoneyText]) while keeping the tile's layout; when it is
 * null the plain [value] string is shown.
 */
@Composable
fun KharchaStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    footnote: String? = null,
    accent: Color = MaterialTheme.colorScheme.primary,
    valueContent: (@Composable () -> Unit)? = null,
) {
    KharchaCard(modifier = modifier) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        if (valueContent != null) {
            valueContent()
        } else {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                color = accent,
            )
        }
        if (footnote != null) {
            Text(
                text = footnote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Circular initial tile used for bills, goals and categories. */
@Composable
fun KharchaInitialTile(
    text: String,
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 44.dp,
    tint: Color = MaterialTheme.colorScheme.primary,
) {
    Box(
        modifier = modifier
            // min, not fixed: the initial can grow instead of clipping at 200% font scale.
            .sizeIn(minWidth = size, minHeight = size)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text.trim().take(1).uppercase().ifEmpty { "?" },
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = tint,
        )
    }
}
