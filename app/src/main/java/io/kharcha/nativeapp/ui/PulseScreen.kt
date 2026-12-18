package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors

@Composable
fun PulseScreen(repository: KharchaRepository, modifier: Modifier = Modifier) {
    val extra = LocalKharchaExtraColors.current
    // Placeholder only: safe-to-spend needs the ported balance engine (logic
    // module) + real repository. The count comes from the injected repo so the
    // hero visibly reflects its data source instead of a hardcoded fake total.
    val count = repository.transactionCount()
    val needsReview = repository.needsReviewCount()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Text(text = "Pulse", style = MaterialTheme.typography.headlineMedium)
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp)
                .semantics { contentDescription = "Safe to spend, amount not calculated yet" },
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "Safe to spend",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "₹—",
                    // Same hero size the real amount will occupy: no layout shift
                    // when the balance engine lands (aiforui /fix-layout-shift).
                    style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text(
                    text = "$count transactions",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
        // Balance-gap style empty state: no balance is inferred from preview rows.
        ExpressiveEmptyState(
            title = "No balance recorded yet",
            message = "Balance gaps will be flagged here.",
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp),
        )
    }
}
