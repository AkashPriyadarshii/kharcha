package io.kharcha.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.Money
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaStatTile
import io.kharcha.nativeapp.ui.design.MoneyText
import io.kharcha.nativeapp.ui.design.pressScale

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
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = "Add transaction", style = MaterialTheme.typography.headlineMedium)

            val paise = state.amountPaise
            val amountColor = if (state.error != null) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.primary
            }
            KharchaStatTile(
                label = "Amount",
                value = "",
                accent = amountColor,
                valueContent = {
                    if (paise != null) {
                        MoneyText(
                            paise = paise,
                            style = MaterialTheme.typography.headlineMedium,
                            color = amountColor,
                        )
                    } else {
                        Text(
                            text = state.amountText.ifBlank { "₹0" },
                            style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                            color = amountColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KharchaPill(
                    text = "Expense",
                    selected = !state.isIncome,
                    selectable = true,
                    onClick = { onKindChange(false) },
                )
                KharchaPill(
                    text = "Income",
                    selected = state.isIncome,
                    selectable = true,
                    onClick = { onKindChange(true) },
                )
            }

            KharchaCard {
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
                Keypad(onKey = onKey, modifier = Modifier.padding(top = 8.dp))
            }

            KharchaCard {
                OutlinedTextField(
                    value = state.merchant,
                    onValueChange = onMerchantChange,
                    label = { Text("Merchant") },
                    placeholder = { Text("Optional") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            KharchaCard {
                Text(text = "Category", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CategoryRegistry.BUILTIN_CATEGORIES.forEach { entry ->
                        KharchaPill(
                            text = entry.name,
                            selected = state.category == entry.name,
                            selectable = true,
                            onClick = { onCategoryChange(entry.name) },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                KharchaPill(text = "Cancel", onClick = onDismiss)
                KharchaPill(
                    text = if (state.isSaving) "Saving…" else "Save",
                    selected = true,
                    enabled = state.canSave,
                    onClick = onSave,
                )
            }
        }
    }
}

@Composable
private fun Keypad(onKey: (String) -> Unit, modifier: Modifier = Modifier) {
    val rows = listOf(
        listOf("7", "8", "9", "÷"),
        listOf("4", "5", "6", "×"),
        listOf("1", "2", "3", "-"),
        listOf(".", "0", "⌫", "+"),
    )
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { key ->
                    KeypadKey(label = key, onKey = onKey, modifier = Modifier.weight(1f))
                }
            }
        }
        KeypadKey(label = "=", onKey = onKey, modifier = Modifier.fillMaxWidth(), primary = true)
    }
}

@Composable
private fun KeypadKey(
    label: String,
    onKey: (String) -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .sizeIn(minHeight = 48.dp)
            .clip(MaterialTheme.shapes.small)
            .background(if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) { onKey(label) }
            .pressScale(interactionSource = interaction)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        )
    }
}
