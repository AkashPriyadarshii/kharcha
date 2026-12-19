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
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors

@Composable
fun PulseRoute(
    repository: KharchaRepository,
    onOpenProfile: () -> Unit,
    onOpenReview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: PulseViewModel = viewModel(factory = pulseViewModelFactory(repository))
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
    // Safe-to-spend stays an honest placeholder until the balance engine is
    // ported: hero size is reserved so the real amount causes no layout shift.
    val count = uiState.transactionCount
    val needsReview = uiState.needsReviewCount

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
                .semantics { contentDescription = "Safe to spend, amount not calculated yet" },
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "Safe to spend",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Not calculated yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Text(
                    text = "₹—",
                    style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp),
                )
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
        // Balance-gap card lands with the balance engine; no balance state
        // is claimed here until then (doubt review M1).
    }
}
