package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kharcha.data.SettingsStore
import io.kharcha.nativeapp.ui.icons.CategoryBadge
import kotlinx.coroutines.launch

@Composable
fun LearnedCategoriesRoute(
    settingsStore: SettingsStore?,
    onBack: () -> Unit,
) {
    val store = remember(settingsStore) { CategoriesStore(settingsStore) }
    val merchantCategories by remember(store) { store.merchantCategoriesFlow() }
        .collectAsStateWithLifecycle(initialValue = emptyMap<String, String>())
    val scope = rememberCoroutineScope()
    val rows = remember(merchantCategories) { learnedCategoryRows(merchantCategories) }

    LearnedCategoriesScreen(
        rows = rows,
        onBack = onBack,
        onForget = { key ->
            scope.launch {
                store.persistMerchantCategories(pruneLearnedCategory(merchantCategories, key))
            }
        },
    )
}

@Composable
fun LearnedCategoriesScreen(
    rows: List<LearnedCategoryRow>,
    onBack: () -> Unit,
    onForget: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text("Back")
            }
            Text(
                text = "Learned categories",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f),
            )
        }

        if (rows.isEmpty()) {
            ExpressiveEmptyState(
                title = "No learned categories yet",
                message = "When you recategorize a merchant, it is remembered here.",
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(rows, key = { it.key }) { row ->
                    LearnedCategoryCard(row = row, onForget = onForget)
                }
            }
        }
    }
}

@Composable
private fun LearnedCategoryCard(
    row: LearnedCategoryRow,
    onForget: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CategoryBadge(category = row.category, size = 40.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.merchant,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${row.direction} · ${row.category}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                onClick = { onForget(row.key) },
                modifier = Modifier.sizeIn(minHeight = 48.dp),
            ) {
                Text("Forget")
            }
        }
    }
}
