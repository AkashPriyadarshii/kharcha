package io.kharcha.nativeapp.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.data.SettingsStore
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.Money
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaProgressBar

/** Single masking boundary for Pulse's inline and hero money text. */
private fun pulseMoney(paise: Long, stealth: Boolean): String =
    if (stealth) "•••••" else Money.formatPaise(paise)

private val RefreshIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "PulseRefresh",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(20f, 12f)
            arcTo(8f, 8f, 0f, isMoreThanHalf = true, isPositiveArc = true, 17.66f, 6.34f)
            lineTo(20f, 8.6f)
        }
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(20f, 4f)
            lineTo(20f, 8.6f)
            lineTo(15.4f, 8.6f)
        }
    }.build()
}

private val ProfileIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "PulseProfile",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(12f, 11.5f)
            arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = true, isPositiveArc = false, 12f, 4.5f)
            arcTo(3.5f, 3.5f, 0f, isMoreThanHalf = true, isPositiveArc = false, 12f, 11.5f)
            close()
        }
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(5f, 19.5f)
            curveTo(5.8f, 16.2f, 8.6f, 14.5f, 12f, 14.5f)
            curveTo(15.4f, 14.5f, 18.2f, 16.2f, 19f, 19.5f)
        }
    }.build()
}

@Composable
fun PulseRoute(
    repository: KharchaRepository,
    settingsStore: SettingsStore?,
    onOpenProfile: () -> Unit,
    onOpenReview: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    val viewModel: PulseViewModel = viewModel(factory = pulseViewModelFactory(repository, settingsStore))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PulseScreen(
        uiState = uiState,
        onOpenProfile = onOpenProfile,
        onOpenReview = onOpenReview,
        onRefresh = viewModel::refresh,
        modifier = modifier,
        stealth = stealth,
    )
}

@Composable
fun PulseScreen(
    uiState: PulseUiState,
    onOpenProfile: () -> Unit,
    onOpenReview: () -> Unit,
    modifier: Modifier = Modifier,
    onRefresh: () -> Unit = {},
    stealth: Boolean = false,
) {
    val extra = LocalKharchaExtraColors.current
    val count = uiState.transactionCount
    val needsReview = uiState.needsReviewCount
    val overLimit = uiState.hasSnapshot && uiState.remainingPaise < 0L
    val heroLabel = when {
        !uiState.hasSnapshot -> "Remaining this month"
        overLimit -> "Above monthly target"
        else -> "Remaining this month"
    }
    val heroPaise = if (overLimit) -uiState.remainingPaise else uiState.remainingPaise
    val heroText = when {
        !uiState.hasSnapshot -> "₹—"
        else -> pulseMoney(heroPaise, stealth)
    }
    val paceText = when {
        uiState.isLoading && !uiState.hasSnapshot -> "Loading your monthly pace…"
        !uiState.hasLimit -> "Set a monthly limit to see your pace."
        !uiState.hasSnapshot -> "Pace unavailable until transactions load."
        uiState.daysOver > 0 -> "${uiState.daysOver} day${if (uiState.daysOver == 1) "" else "s"} over even pace · ${uiState.daysLeft} day${if (uiState.daysLeft == 1) "" else "s"} left"
        uiState.daysOver < 0 -> "${-uiState.daysOver} day${if (uiState.daysOver == -1) "" else "s"} under even pace · ${uiState.daysLeft} day${if (uiState.daysLeft == 1) "" else "s"} left"
        else -> "On even pace · ${uiState.daysLeft} day${if (uiState.daysLeft == 1) "" else "s"} left"
    }
    val heroColor = when {
        overLimit -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Kharcha",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Pulse",
                    style = MaterialTheme.typography.headlineMedium,
                )
            }
            PulseHeaderIconButton(
                icon = RefreshIcon,
                contentDescription = "Refresh summary",
                borderColor = extra.hairline,
                onClick = onRefresh,
            )
            PulseHeaderIconButton(
                icon = ProfileIcon,
                contentDescription = "Profile",
                borderColor = extra.hairline,
                onClick = onOpenProfile,
            )
        }

        KharchaCard(
            contentPadding = PaddingValues(20.dp),
            modifier = Modifier.semantics(mergeDescendants = true) {
                contentDescription = when {
                    !uiState.hasSnapshot -> "Remaining this month, unavailable"
                    stealth -> "$heroLabel, amount hidden"
                    else -> "$heroLabel $heroText, spent ${Money.formatPaise(uiState.monthSpendPaise ?: 0L)} " +
                        "of ${Money.formatPaise(uiState.monthlyLimitPaise)} limit this month"
                }
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = heroLabel,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (uiState.hasLimit) {
                    Text(
                        text = "of ${pulseMoney(uiState.monthlyLimitPaise, stealth)}",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Use a responsive non-ellipsized Text so wide amounts and 200% font
            // scale never clip to "₹1,0…" on compact phones (320dp+).
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            ) {
                val heroStyle = when {
                    maxWidth < 260.dp || heroText.length > 12 -> MaterialTheme.typography.headlineLarge
                    heroText.length > 9 -> MaterialTheme.typography.displayMedium
                    else -> MaterialTheme.typography.displayLarge
                }.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum",
                )
                Text(
                    text = heroText,
                    style = heroStyle,
                    color = heroColor,
                    maxLines = 2,
                    softWrap = true,
                )
            }

            Text(
                text = paceText,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )

            if (uiState.hasSnapshot) {
                KharchaProgressBar(
                    fraction = uiState.spentPct / 100f,
                    color = heroColor,
                    modifier = Modifier
                        .padding(top = 16.dp)
                        .semantics {
                            contentDescription = "${uiState.spentPct} percent of monthly limit spent"
                        },
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Spent ${pulseMoney(uiState.monthSpendPaise ?: 0L, stealth)} of " +
                            "${pulseMoney(uiState.monthlyLimitPaise, stealth)} limit",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${uiState.spentPct}%",
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = heroColor,
                    )
                }
                if (!overLimit) {
                    Text(
                        text = "${pulseMoney(uiState.dailySafePaise, stealth)} a day to stay on pace",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            when {
                uiState.isLoading -> {
                    Text(
                        text = "Loading transactions…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                uiState.error == null -> {
                    Text(
                        text = "$count transaction${if (count == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        }

        if (uiState.error != null) {
            KharchaCard(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = uiState.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onRefresh,
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = "Retry")
                    }
                }
            }
        }

        if (needsReview > 0 && !uiState.isLoading) {
            Button(
                onClick = onOpenReview,
                modifier = Modifier
                    .fillMaxWidth()
                    .sizeIn(minHeight = 48.dp),
            ) {
                Text(
                    text = "Review $needsReview transaction${if (needsReview == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
private fun PulseHeaderIconButton(
    icon: ImageVector,
    contentDescription: String,
    borderColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
