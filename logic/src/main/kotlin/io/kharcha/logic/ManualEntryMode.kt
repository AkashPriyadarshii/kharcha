package io.kharcha.logic

/**
 * Port of `src/utils/manualEntryMode.ts`.
 *
 * Pure config/mode logic shared by the manual-entry sheet; the UI consumers
 * (segmented control, modal chrome) stay outside the logic module.
 *
 * Port notes:
 * - The JS string union `'expense' | 'income' | 'transfer'` becomes [ManualEntryMode],
 *   whose [ManualEntryMode.wire] value is the exact JS string. Declaration order
 *   matches the JS union order and [MANUAL_ENTRY_MODES].
 * - The category comparisons are exact and case-sensitive in JS; `JsCompat.trimJs`
 *   and case folding are deliberately NOT applied (JS does neither).
 * - `!currentCategory` is a JS truthiness check; for a declared `string` the only
 *   falsy value is `""`, so it maps to `isEmpty()`. `null`/`undefined` are outside
 *   the TS type and unrepresentable behind the non-null Kotlin parameter.
 * - No default parameter values exist in JS; all config fields are required.
 * - No object/map lookups, so key order is not a factor here.
 */

enum class ManualEntryMode(val wire: String) {
    EXPENSE("expense"),
    INCOME("income"),
    TRANSFER("transfer"),
}

data class ManualEntryModeOption(val key: ManualEntryMode, val label: String)

data class ManualEntryConfig(
    val isIncome: Boolean,
    val category: String,
    val defaultMerchant: String,
    val title: String,
    val submitLabel: String,
)

val MANUAL_ENTRY_MODES: List<ManualEntryModeOption> = listOf(
    ManualEntryModeOption(ManualEntryMode.EXPENSE, "Expense"),
    ManualEntryModeOption(ManualEntryMode.INCOME, "Income"),
    ManualEntryModeOption(ManualEntryMode.TRANSFER, "Transfer"),
)

fun resolveManualEntryConfig(mode: ManualEntryMode, currentCategory: String): ManualEntryConfig {
    if (mode == ManualEntryMode.INCOME) {
        return ManualEntryConfig(
            isIncome = true,
            category = "Income",
            defaultMerchant = "Income",
            title = "Add Income",
            submitLabel = "Add Income",
        )
    }
    if (mode == ManualEntryMode.TRANSFER) {
        return ManualEntryConfig(
            isIncome = false,
            category = "Transfer",
            defaultMerchant = "Self Transfer",
            title = "Add Transfer",
            submitLabel = "Add Transfer",
        )
    }
    val normalizedCategory =
        if (currentCategory == "Income" || currentCategory == "Transfer" || currentCategory.isEmpty()) {
            "Food"
        } else {
            currentCategory
        }
    return ManualEntryConfig(
        isIncome = false,
        category = normalizedCategory,
        defaultMerchant = "Cash Expense",
        title = "Add Expense",
        submitLabel = "Add Expense",
    )
}
