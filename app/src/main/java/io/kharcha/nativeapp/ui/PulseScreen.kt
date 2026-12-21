package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.data.SettingsStore
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.Money
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.MoneyText

/** Single masking boundary for Pulse's inline money sentences. */
private fun pulseMoney(paise: Long, stealth: Boolean): String =
    if (stealth) "•••••" else Money.formatPaise(paise)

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

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextButton(onClick = onRefresh, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
            Text(text = "Refresh")
        }
        Text(text = "Pulse", style = MaterialTheme.typography.headlineMedium)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = when {
                        !uiState.hasSnapshot -> "Remaining this month, unavailable"
                        stealth -> "$heroLabel, amount hidden"
                        else -> "$heroLabel $heroText, spent ${Money.formatPaise(uiState.monthSpendPaise ?: 0L)} " +
                            "of ${Money.formatPaise(uiState.monthlyLimitPaise)} limit this month"
                    }
                },
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = heroLabel,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Hero size is reserved in every state (loading/unset/real):
                // displayLarge always renders, so landing values never shift layout.
                if (uiState.hasSnapshot) {
                    MoneyText(
                        paise = heroPaise,
                        stealth = stealth,
                        style = MaterialTheme.typography.displayLarge,
                        color = if (overLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                } else {
                    Text(
                        text = heroText,
                        style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                if (uiState.hasSnapshot) {
                    LinearProgressIndicator(
                        progress = { uiState.spentPct / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                            .semantics { contentDescription = "${uiState.spentPct} percent of monthly limit spent" },
                        color = if (overLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Spent ${pulseMoney(uiState.monthSpendPaise ?: 0L, stealth)} of " +
                            "${pulseMoney(uiState.monthlyLimitPaise, stealth)} limit",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    if (!overLimit) {
                        Text(
                            text = "${pulseMoney(uiState.dailySafePaise, stealth)} a day to stay on pace",
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    Text(
                        text = paceText,
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else {
                    Text(
                        text = paceText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Text(
                    text = when {
                        uiState.isLoading -> "Loading transactions…"
                        uiState.error != null -> uiState.error
                        else -> "$count transaction${if (count == 1) "" else "s"}"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = if (uiState.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (needsReview > 0) {
                    Text(
                        text = "$needsReview transaction${if (needsReview == 1) "" else "s"} need${if (needsReview == 1) "s" else ""} review",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = extra.warn,
                        modifier = Modifier
                            .padding(top = 12.dp)
                            .sizeIn(minHeight = 48.dp),
                    )
                }
            }
        }
        if (needsReview > 0) {
            Button(
                onClick = onOpenReview,
                modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
            ) {
                Text(
                    text = "Review $needsReview transaction${if (needsReview == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
        OutlinedButton(
            onClick = onOpenProfile,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Profile")
        }
    }
}
