package io.kharcha.nativeapp.ui

import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.formatEditAmountPaise
import io.kharcha.logic.parseEditAmountPaise

/**
 * Pure rules for the ledger edit sheet and the ledger's undo affordance
 * (clean-room port of JS `TransactionEditModal` / `undoDelete`).
 *
 * The amount is part of the form as rupees text; [parseEditAmountPaise] is the
 * single gate (positive, JS-safe paise) shared with the store.
 */

/** Editable fields of one transaction. */
data class LedgerEditForm(
    val merchant: String,
    val category: String,
    val note: String,
    val isIncome: Boolean,
    val amountText: String,
)

/** Field-level messages; null means that field is valid. */
data class LedgerEditValidation(
    val merchantError: String? = null,
    val categoryError: String? = null,
    val amountError: String? = null,
) {
    val isValid: Boolean
        get() = merchantError == null && categoryError == null && amountError == null
}

/** The JS edit modal falls back to "Other" when a row has no category. */
internal const val LedgerEditFallbackCategory = "Other"

/** Initial form values from the stored row (JS lazy-init / reseed). */
fun ledgerEditSeed(tx: StoredTransaction): LedgerEditForm = LedgerEditForm(
    merchant = tx.merchant,
    category = tx.category.ifBlank { LedgerEditFallbackCategory },
    note = tx.note.orEmpty(),
    isIncome = tx.isIncome,
    amountText = formatEditAmountPaise(tx.amountPaise),
)

/**
 * Category pills: visible registry entries in registry order, plus the row's
 * current category when the registry doesn't know it. Legacy or special names
 * stay selectable so editing can never silently re-categorise a row.
 */
fun ledgerEditCategoryOptions(entries: List<CategoryEntry>, current: String): List<String> {
    val names = CategoryRegistry.visibleCategories(entries).map { it.name }.toMutableList()
    val trimmed = current.trim()
    if (trimmed.isNotEmpty() && trimmed !in names) names.add(trimmed)
    return names
}

/**
 * Merchant is required (trimmed), category must be one of [categoryOptions],
 * and the amount must be a positive, JS-safe number of paise.
 */
fun validateLedgerEdit(form: LedgerEditForm, categoryOptions: List<String>): LedgerEditValidation {
    val merchantError = if (form.merchant.trim().isEmpty()) "Enter a merchant name." else null
    val category = form.category.trim()
    val categoryError = when {
        category.isEmpty() -> "Pick a category."
        categoryOptions.none { it.trim() == category } -> "Unknown category: $category"
        else -> null
    }
    val amountError =
        if (parseEditAmountPaise(form.amountText) == null) "Enter a positive amount." else null
    return LedgerEditValidation(
        merchantError = merchantError,
        categoryError = categoryError,
        amountError = amountError,
    )
}

/** True when the form differs from the seed; whitespace-only edits don't count. */
fun isLedgerEditDirty(seed: LedgerEditForm, form: LedgerEditForm): Boolean =
    seed.merchant.trim() != form.merchant.trim() ||
        seed.category.trim() != form.category.trim() ||
        seed.note.trim() != form.note.trim() ||
        seed.isIncome != form.isIncome ||
        seed.amountText.trim() != form.amountText.trim()

/**
 * JS category-pill side effect: Income/Refund imply income, Loan keeps the
 * current flag, every other category (including Transfer) means expense.
 */
fun ledgerEditIncomeForCategory(category: String, current: Boolean): Boolean =
    when (category.trim()) {
        "Income", "Refund" -> true
        "Loan" -> current
        else -> false
    }

// ---- Receipt thumbnail decoding -----------------------------------------

/**
 * Power-of-two `BitmapFactory.Options.inSampleSize` so a decoded receipt never
 * exceeds [targetMaxPx] on its longer edge. Bounds-sampling keeps a multi-MB
 * photo from being decoded full-size just to draw a thumbnail. Invalid bounds
 * or a non-positive target fall back to 1 (no subsampling).
 */
fun receiptDecodeSampleSize(width: Int, height: Int, targetMaxPx: Int): Int {
    if (width <= 0 || height <= 0 || targetMaxPx <= 0) return 1
    val longest = maxOf(width, height).toLong()
    val target = targetMaxPx.toLong()
    var sample = 1
    while (longest / sample > target && sample < (1 shl 30)) sample *= 2
    return sample
}

// ---- Batch delete / undo outcomes ----------------------------------------

/** Batch delete counts plus the ids that actually went through, so Undo is exact. */
data class BatchDeleteOutcome(
    val result: BatchDeleteResult,
    val deletedIds: List<Long> = emptyList(),
)

/** Honest per-id outcome of undoing a batch delete. */
data class BatchRestoreResult(
    val restoredIds: List<Long> = emptyList(),
    val failedIds: List<Long> = emptyList(),
) {
    val restored: Int get() = restoredIds.size
    val failed: Int get() = failedIds.size
}

/** Human summary of an undo, singular-aware and never rounded up. */
fun batchRestoreMessage(result: BatchRestoreResult): String {
    fun count(n: Int) = "$n transaction${if (n == 1) "" else "s"}"
    return when {
        result.restored == 0 && result.failed == 0 -> "Nothing to restore."
        result.failed == 0 -> "Restored ${count(result.restored)}."
        result.restored == 0 -> "Couldn't restore ${count(result.failed)}."
        else -> "Restored ${result.restored} · ${result.failed} failed."
    }
}
