package io.kharcha.nativeapp.ui

import io.kharcha.logic.LedgerFilterId
import io.kharcha.logic.LedgerSortKey

/** One ledger filter chip: the ported filter id plus its JS label. */
data class LedgerFilterChip(val id: LedgerFilterId, val label: String)

/** JS ledger.tsx FILTERS: order and labels are part of the screen contract. */
val LedgerFilterChips: List<LedgerFilterChip> = listOf(
    LedgerFilterChip(LedgerFilterId.ALL, "All"),
    LedgerFilterChip(LedgerFilterId.DEBIT, "Debits"),
    LedgerFilterChip(LedgerFilterId.INCOME, "Income"),
    LedgerFilterChip(LedgerFilterId.TRANSFER, "Transfers"),
    LedgerFilterChip(LedgerFilterId.RUPAY, "RuPay CC"),
    LedgerFilterChip(LedgerFilterId.LITE, "UPI Lite"),
    LedgerFilterChip(LedgerFilterId.REVIEW, "Review"),
    LedgerFilterChip(LedgerFilterId.UNSORTED, "Unsorted"),
)

/** JS ledger.tsx SORT_ORDER: the order the sort menu lists options in. */
val LedgerSortOrder: List<LedgerSortKey> = listOf(
    LedgerSortKey.NEWEST,
    LedgerSortKey.OLDEST,
    LedgerSortKey.AMOUNT_DESC,
    LedgerSortKey.AMOUNT_ASC,
    LedgerSortKey.NAME,
)

/**
 * Route-param parsing for the ledger deep link. Only `review` selects a
 * non-default chip; an absent or unknown value falls back to All.
 */
fun parseInitialLedgerFilter(raw: String?): LedgerFilterId =
    if (raw == "review") LedgerFilterId.REVIEW else LedgerFilterId.ALL

/** JS ledger.tsx SORT_LABELS. */
fun ledgerSortLabel(key: LedgerSortKey): String = when (key) {
    LedgerSortKey.NEWEST -> "Newest"
    LedgerSortKey.OLDEST -> "Oldest"
    LedgerSortKey.AMOUNT_DESC -> "Amount ↓"
    LedgerSortKey.AMOUNT_ASC -> "Amount ↑"
    LedgerSortKey.NAME -> "Name A–Z"
}

/** Pluralized result count shown above the list (JS `${n} transaction(s)`). */
fun ledgerCountLabel(count: Int): String =
    "$count transaction${if (count == 1) "" else "s"}"

/** True when the search field or a non-default chip is narrowing the list. */
fun hasActiveLedgerFilters(query: String, filter: LedgerFilterId): Boolean =
    query.isNotBlank() || filter != LedgerFilterId.ALL
