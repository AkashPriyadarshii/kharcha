package io.kharcha.nativeapp.ui

import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.CategoryRegistry

/**
 * Pure rules for the ledger edit sheet (clean-room port of JS
 * `TransactionEditModal`).
 *
 * The amount is deliberately absent from the form: the KharchaRepository seam
 * has no amount-carrying update, so the sheet shows it read-only instead of
 * pretending to edit it.
 */

/** Editable fields of one transaction; the amount is not part of the form. */
data class LedgerEditForm(
    val merchant: String,
    val category: String,
    val note: String,
    val isIncome: Boolean,
)

/** Field-level messages; null means that field is valid. */
data class LedgerEditValidation(
    val merchantError: String? = null,
    val categoryError: String? = null,
) {
    val isValid: Boolean get() = merchantError == null && categoryError == null
}

/** The JS edit modal falls back to "Other" when a row has no category. */
internal const val LedgerEditFallbackCategory = "Other"

/** Initial form values from the stored row (JS lazy-init / reseed). */
fun ledgerEditSeed(tx: StoredTransaction): LedgerEditForm = LedgerEditForm(
    merchant = tx.merchant,
    category = tx.category.ifBlank { LedgerEditFallbackCategory },
    note = tx.note.orEmpty(),
    isIncome = tx.isIncome,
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

/** Merchant is required (trimmed); category must be one of [categoryOptions]. */
fun validateLedgerEdit(form: LedgerEditForm, categoryOptions: List<String>): LedgerEditValidation {
    val merchantError = if (form.merchant.trim().isEmpty()) "Enter a merchant name." else null
    val category = form.category.trim()
    val categoryError = when {
        category.isEmpty() -> "Pick a category."
        categoryOptions.none { it.trim() == category } -> "Unknown category: $category"
        else -> null
    }
    return LedgerEditValidation(merchantError = merchantError, categoryError = categoryError)
}

/** True when the form differs from the seed; whitespace-only edits don't count. */
fun isLedgerEditDirty(seed: LedgerEditForm, form: LedgerEditForm): Boolean =
    seed.merchant.trim() != form.merchant.trim() ||
        seed.category.trim() != form.category.trim() ||
        seed.note.trim() != form.note.trim() ||
        seed.isIncome != form.isIncome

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
