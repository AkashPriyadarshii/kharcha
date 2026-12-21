package io.kharcha.nativeapp.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.parseEditAmountPaise
import io.kharcha.nativeapp.ui.design.KharchaPill
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Ledger row editor (JS `TransactionEditModal`): amount, merchant, category,
 * note and income flag, plus soft delete behind a confirm dialog.
 *
 * State lives in the composition instead of a ViewModel on purpose: the sheet
 * is mounted per tap, and an Activity-scoped ViewModel keyed by transaction id
 * would keep a stale form (and a spent "saved" flag) the next time the same row
 * is opened.
 *
 * Save goes through [KharchaRepository.updateTransactionPreservingReview] (not
 * the review-clearing `updateTransaction`) for fields, and
 * [KharchaRepository.updateTransactionAmount] for the amount. A field edit
 * must not silently clear a pending review flag; the row stays flagged until
 * the Review inbox resolves it, and the sheet says so.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerEditSheet(
    tx: StoredTransaction,
    repository: KharchaRepository,
    stealth: Boolean = false,
    onDismiss: () -> Unit,
    onFinished: () -> Unit,
    categoryEntries: List<CategoryEntry> = CategoryRegistry.BUILTIN_CATEGORIES,
) {
    val seed = remember(tx.id) { ledgerEditSeed(tx) }
    val categoryOptions = remember(seed.category, categoryEntries) {
        ledgerEditCategoryOptions(categoryEntries, seed.category)
    }
    var form by remember(tx.id) { mutableStateOf(seed) }
    var attemptedSave by remember(tx.id) { mutableStateOf(false) }
    var saving by remember(tx.id) { mutableStateOf(false) }
    var error by remember(tx.id) { mutableStateOf<String?>(null) }
    var confirmDelete by remember(tx.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val validation = validateLedgerEdit(form, categoryOptions)
    val dirty = isLedgerEditDirty(seed, form)
    val merchantError = validation.merchantError
    val categoryError = validation.categoryError
    val amountError = validation.amountError
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val onSave: () -> Unit = {
        attemptedSave = true
        val pending = form
        val pendingAmount = parseEditAmountPaise(pending.amountText)
        if (!saving && dirty && validation.isValid && pendingAmount != null) {
            val amountToSave = pendingAmount
            saving = true
            error = null
            scope.launch {
                try {
                    val (fieldsSaved, amountSaved) = withContext(Dispatchers.IO) {
                        val fields = repository.updateTransactionPreservingReview(
                            id = tx.id,
                            merchant = pending.merchant.trim(),
                            category = pending.category.trim(),
                            note = pending.note.trim().ifEmpty { null },
                            isIncome = pending.isIncome,
                        )
                        val amount = if (amountToSave != tx.amountPaise) {
                            repository.updateTransactionAmount(tx.id, amountToSave)
                        } else {
                            true
                        }
                        fields to amount
                    }
                    saving = false
                    when {
                        fieldsSaved && amountSaved -> onFinished()
                        !fieldsSaved && !amountSaved -> error =
                            "Couldn't save changes. The transaction may have changed or been deleted."
                        else -> error =
                            "Some changes were saved, but not all. Reopen the transaction to check."
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    saving = false
                    error = "Couldn't save changes. ${e.message ?: "Try again."}"
                }
            }
        }
    }

    val onDeleteConfirmed: () -> Unit = {
        confirmDelete = false
        saving = true
        error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { repository.softDelete(tx.id) }
                saving = false
                onFinished()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saving = false
                error = "Couldn't delete the transaction. ${e.message ?: "Try again."}"
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!saving) onDismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (tx.needsReview) "Review transaction" else "Edit transaction",
                style = MaterialTheme.typography.headlineMedium,
            )

            OutlinedTextField(
                value = form.amountText,
                onValueChange = {
                    form = form.copy(amountText = it)
                    error = null
                },
                label = { Text(text = "Amount (₹)") },
                singleLine = true,
                isError = attemptedSave && amountError != null,
                supportingText = if (attemptedSave && amountError != null) {
                    { Text(text = amountError) }
                } else {
                    null
                },
                visualTransformation = if (stealth) {
                    PasswordVisualTransformation()
                } else {
                    VisualTransformation.None
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Decimal,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = form.merchant,
                onValueChange = {
                    form = form.copy(merchant = it)
                    error = null
                },
                label = { Text(text = "Merchant") },
                singleLine = true,
                isError = attemptedSave && merchantError != null,
                supportingText = if (attemptedSave && merchantError != null) {
                    { Text(text = merchantError) }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            Text(text = "Category", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                categoryOptions.forEach { name ->
                    KharchaPill(
                        text = name,
                        selected = form.category == name,
                        selectable = true,
                        onClick = {
                            form = form.copy(
                                category = name,
                                isIncome = ledgerEditIncomeForCategory(name, form.isIncome),
                            )
                            error = null
                        },
                    )
                }
            }
            if (attemptedSave && categoryError != null) {
                Text(
                    text = categoryError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KharchaPill(
                    text = "Expense",
                    selected = !form.isIncome,
                    selectable = true,
                    onClick = { form = form.copy(isIncome = false) },
                )
                KharchaPill(
                    text = "Income",
                    selected = form.isIncome,
                    selectable = true,
                    onClick = { form = form.copy(isIncome = true) },
                )
            }

            OutlinedTextField(
                value = form.note,
                onValueChange = {
                    form = form.copy(note = it)
                    error = null
                },
                label = { Text(text = "Note (optional)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            val meta = listOfNotNull(
                tx.bankName,
                tx.accountMask?.let { "••$it" },
                tx.upiRef?.let { "Ref $it" },
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (tx.needsReview) {
                Text(
                    text = "This transaction is flagged for review. Saving keeps the flag; " +
                        "approve it from the Review inbox.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = { confirmDelete = true },
                    enabled = !saving,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = "Delete", color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onDismiss,
                    enabled = !saving,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = "Cancel")
                }
                Button(
                    onClick = onSave,
                    enabled = dirty && !saving,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = if (saving) "Saving…" else "Save")
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(text = "Delete transaction?") },
            text = { Text(text = "This removes the transaction from your ledger. There's no undo in this sheet.") },
            confirmButton = {
                TextButton(onClick = onDeleteConfirmed) {
                    Text(text = "Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(text = "Cancel")
                }
            },
        )
    }
}
