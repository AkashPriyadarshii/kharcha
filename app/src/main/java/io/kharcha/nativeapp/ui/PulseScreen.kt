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

@Composable
fun PulseRoute(
    repository: KharchaRepository,
    settingsStore: SettingsStore?,
    onOpenProfile: () -> Unit,
    onOpenReview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: PulseViewModel = viewModel(factory = pulseViewModelFactory(repository, settingsStore))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PulseScreen(
        uiState = uiState,
        onOpenProfile = onOpenProfile,
        onOpenReview = onOpenReview,
        onRefresh = viewModel::refresh,
        modifier = modifier,
    )
}

@Composable
fun PulseScreen(
    uiState: PulseUiState,
    onOpenProfile: () -> Unit,
    onOpenReview: () -> Unit,
    modifier: Modifier = Modifier,
    onRefresh: () -> Unit = {},
) {
    val extra = LocalKharchaExtraColors.current
    val count = uiState.transactionCount
    val needsReview = uiState.needsReviewCount
    val overLimit = uiState.hasLimit && uiState.remainingPaise < 0L
    val heroLabel = when {
        !uiState.hasLimit -> "Safe to spend"
        overLimit -> "Above monthly target"
        else -> "Safe to spend"
    }
    val heroText = when {
        uiState.isLoading && !uiState.hasLimit -> "₹—"
        !uiState.hasLimit -> "₹—"
        else -> Money.formatPaise(if (overLimit) -uiState.remainingPaise else uiState.remainingPaise)
    }
    val paceText = when {
        !uiState.hasLimit -> "Set a monthly limit to see your pace."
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
                    contentDescription = if (uiState.hasLimit) {
                        "$heroLabel $heroText, spent ${Money.formatPaise(uiState.monthSpendPaise)} " +
                            "of ${Money.formatPaise(uiState.monthlyLimitPaise)} limit this month"
                    } else {
                        "Safe to spend, monthly limit not set"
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
                Text(
                    text = heroText,
                    style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                    color = if (overLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (uiState.hasLimit) {
                    LinearProgressIndicator(
                        progress = { uiState.spentPct / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp)
                            .semantics { contentDescription = "${uiState.spentPct} percent of monthly limit spent" },
                        color = if (overLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Spent ${Money.formatPaise(uiState.monthSpendPaise)} of " +
                            "${Money.formatPaise(uiState.monthlyLimitPaise)} limit",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    if (!overLimit) {
                        Text(
                            text = "${Money.formatPaise(uiState.dailySafePaise)} a day to stay on pace",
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
                        else -> "$count transactions"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = if (uiState.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (needsReview > 0) {
                    Text(
                        text = "$needsReview transactions need review",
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
                    text = "Review $needsReview transactions",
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
