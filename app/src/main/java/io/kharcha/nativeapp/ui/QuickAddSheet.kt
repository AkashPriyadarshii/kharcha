package io.kharcha.nativeapp.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.Money

/** Hosts the quick-add sheet; closes and refreshes the ledger after a saved insert. */
@Composable
fun QuickAddRoute(
    repository: KharchaRepository,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val viewModel: QuickAddViewModel = viewModel(factory = quickAddViewModelFactory(repository))
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(state.saved) {
        if (state.saved) {
            // Reset before closing so reopening the sheet doesn't auto-close.
            viewModel.consumeSaved()
            onSaved()
        }
    }
    QuickAddSheet(
        state = state,
        onAmountChange = viewModel::onAmountTextChange,
        onKey = viewModel::onKey,
        onMerchantChange = viewModel::onMerchantChange,
        onCategoryChange = viewModel::onCategoryChange,
        onKindChange = viewModel::onKindChange,
        onSave = viewModel::save,
        onDismiss = onDismiss,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddSheet(
    state: QuickAddUiState,
    onAmountChange: (String) -> Unit,
    onKey: (String) -> Unit,
    onMerchantChange: (String) -> Unit,
    onCategoryChange: (String) -> Unit,
    onKindChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = "Add transaction", style = MaterialTheme.typography.headlineSmall)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !state.isIncome,
                    onClick = { onKindChange(false) },
                    label = { Text("Expense") },
                )
                FilterChip(
                    selected = state.isIncome,
                    onClick = { onKindChange(true) },
                    label = { Text("Income") },
                )
            }

            val paise = state.amountPaise
            OutlinedTextField(
                value = state.amountText,
                onValueChange = onAmountChange,
                label = { Text("Amount (₹)") },
                placeholder = { Text("0.00") },
                singleLine = true,
                isError = state.error != null,
                supportingText = {
                    Text(
                        text = when {
                            state.error != null -> state.error
                            paise != null -> "${Money.formatPaise(paise)} = $paise paise"
                            else -> "Use the keypad or type rupees, then tap ="
                        },
                    )
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )

            Keypad(onKey = onKey)

            OutlinedTextField(
                value = state.merchant,
                onValueChange = onMerchantChange,
                label = { Text("Merchant") },
                placeholder = { Text("Optional") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(text = "Category", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CategoryRegistry.BUILTIN_CATEGORIES.forEach { entry ->
                    FilterChip(
                        selected = state.category == entry.name,
                        onClick = { onCategoryChange(entry.name) },
                        label = { Text(entry.name) },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                    Text("Cancel")
                }
                Button(
                    onClick = onSave,
                    enabled = state.canSave,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(if (state.isSaving) "Saving…" else "Save")
                }
            }
        }
    }
}

@Composable
private fun Keypad(onKey: (String) -> Unit) {
    val rows = listOf(
        listOf("7", "8", "9", "÷"),
        listOf("4", "5", "6", "×"),
        listOf("1", "2", "3", "-"),
        listOf(".", "0", "⌫", "+"),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { key ->
                    Button(
                        onClick = { onKey(key) },
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) {
                        Text(text = key, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
        Button(
            onClick = { onKey("=") },
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            Text(text = "=", style = MaterialTheme.typography.titleMedium)
        }
    }
}
