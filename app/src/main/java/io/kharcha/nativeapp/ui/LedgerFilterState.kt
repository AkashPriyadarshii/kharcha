package io.kharcha.nativeapp.ui

import io.kharcha.logic.CsvBuild
import io.kharcha.logic.CsvExportRow
import io.kharcha.logic.DayGroupableTransaction
import io.kharcha.logic.FilterableTransaction
import io.kharcha.logic.FilteredTotals
import io.kharcha.logic.LedgerDayRow
import io.kharcha.logic.LedgerFilterId
import io.kharcha.logic.LedgerSortKey
import io.kharcha.logic.Money
import io.kharcha.logic.TotalableTransaction
import io.kharcha.logic.buildDayRows
import io.kharcha.logic.computeFilteredTotals
import io.kharcha.logic.reconcileSelectedIds
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
 * Route params for the ledger deep link, parsed once on entry: chip filter,
 * free-text search and an exact category match. Every field has a neutral
 * default so a caller that knows only one arg still compiles.
 */
data class LedgerInitialFilter(
    val filter: LedgerFilterId = LedgerFilterId.ALL,
    val query: String = "",
    val category: String? = null,
)

/**
 * Route-param parsing for the ledger deep link. Only `review` selects a
 * non-default chip; an absent or unknown value falls back to All. Query and
 * category are trimmed, and blank values are dropped instead of filtering on
 * an empty string. All three can combine (chip AND query AND category).
 */
fun parseInitialLedgerFilter(
    raw: String?,
    query: String? = null,
    category: String? = null,
): LedgerInitialFilter = LedgerInitialFilter(
    filter = if (raw == "review") LedgerFilterId.REVIEW else LedgerFilterId.ALL,
    query = query?.trim().orEmpty(),
    category = category?.trim()?.takeIf { it.isNotEmpty() },
)

/**
 * Percent-encodes one optional ledger route arg (UTF-8). Space becomes %20,
 * not '+', because Navigation decodes query values with Uri.decode, which
 * leaves a literal '+' untouched.
 */
fun encodeLedgerRouteArg(value: String?): String =
    if (value.isNullOrEmpty()) "" else URLEncoder.encode(value, "UTF-8").replace("+", "%20")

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

/** True when the search field, a non-default chip or a category is narrowing the list. */
fun hasActiveLedgerFilters(
    query: String,
    filter: LedgerFilterId,
    category: String? = null,
): Boolean =
    query.isNotBlank() || filter != LedgerFilterId.ALL || !category.isNullOrBlank()

// ---- Selection -----------------------------------------------------------

/** Adds or removes one row id (JS toggleSelection). */
fun toggleLedgerSelection(selected: Set<Long>, id: Long): Set<Long> =
    if (id in selected) selected - id else selected + id

/** Select-all for the filtered set, in list order (JS has no select-all; this is the native affordance). */
fun selectAllFiltered(visible: List<FilterableTransaction>): Set<Long> =
    visible.mapTo(LinkedHashSet(visible.size)) { it.id }

/**
 * Prunes selected ids that fell out of the filtered set. Delegates to the
 * ported logic reconcileSelectedIds so the "unchanged set is returned as-is"
 * identity behaviour matches JS.
 */
fun reconcileLedgerSelection(selected: Set<Long>, visible: List<FilterableTransaction>): Set<Long> =
    reconcileSelectedIds(selected, visible)

/** True when every filtered row is selected (and the filtered set is non-empty). */
fun isAllFilteredSelected(selected: Set<Long>, visible: List<FilterableTransaction>): Boolean =
    visible.isNotEmpty() && visible.all { it.id in selected }

// ---- Totals --------------------------------------------------------------

/** Totals for the filtered rows through the ported computeFilteredTotals. */
fun ledgerFilteredTotals(rows: List<FilterableTransaction>): FilteredTotals =
    computeFilteredTotals(
        rows.map {
            TotalableTransaction(
                category = it.category,
                amountPaise = it.amountPaise,
                isIncome = it.isIncome,
                isDeleted = it.isDeleted,
                paymentMethod = it.paymentMethod,
            )
        },
    )

/**
 * Period totals line: JS shows spend and income; the native line adds net
 * (income - spend) because the task contract asks for it. The two source
 * figures come from the ported totals, net is only their display difference.
 */
fun ledgerTotalsLabel(totals: FilteredTotals, stealth: Boolean): String {
    if (stealth) return "Spent •••• · Income +•••• · Net ••••"
    val net = totals.incomePaise - totals.spentPaise
    return "Spent ${Money.formatPaise(totals.spentPaise)} · " +
        "Income +${Money.formatPaise(totals.incomePaise)} · " +
        "Net ${Money.formatPaise(net, showPlus = true)}"
}

// ---- Day grouping --------------------------------------------------------

/**
 * Maps a filtered row to the day-grouping input shape. A null timestamp maps
 * to Long.MIN_VALUE, which LedgerDays treats as outside the JS Date range and
 * buckets as "header:NaN-NaN-NaN" exactly like JS `new Date(undefined)`.
 */
private fun FilterableTransaction.toDayGroupable(): DayGroupableTransaction =
    DayGroupableTransaction(
        id = id,
        timestampMs = timestampMs ?: Long.MIN_VALUE,
        amountPaise = amountPaise,
        isIncome = isIncome,
        category = category,
        paymentMethod = paymentMethod,
        isDeleted = isDeleted,
    )

/**
 * JS ledger.tsx listRows: day-grouped only for NEWEST (the one sort that reads
 * correctly newest-first); every other sort stays a flat stream with group
 * edges collapsed to the list edges.
 */
fun ledgerDayRows(sorted: List<FilterableTransaction>, sortKey: LedgerSortKey): List<LedgerDayRow> =
    if (sortKey == LedgerSortKey.NEWEST) {
        buildDayRows(sorted.map { it.toDayGroupable() })
    } else {
        sorted.mapIndexed { index, tx ->
            LedgerDayRow.Tx(
                tx = tx.toDayGroupable(),
                isFirstInGroup = index == 0,
                isLastInGroup = index == sorted.lastIndex,
            )
        }
    }

/** Date label for a day header (JS formatDateDefault; native rows use the same named-month style). */
fun ledgerDayDateLabel(dateMs: Long?): String =
    if (dateMs == null) "—"
    else SimpleDateFormat("dd MMM yyyy", Locale.forLanguageTag("en-IN")).format(Date(dateMs))

// ---- CSV export ----------------------------------------------------------

/**
 * CSV rows for the filtered list. A null timestamp maps to 0 so the export
 * never throws; real ledger rows always carry a timestamp.
 */
fun ledgerCsvRows(rows: List<FilterableTransaction>): List<CsvExportRow> =
    rows.map {
        CsvExportRow(
            id = it.id,
            timestampMs = it.timestampMs ?: 0L,
            merchant = it.merchant,
            category = it.category,
            isIncome = it.isIncome,
            amountPaise = it.amountPaise,
            paymentMethod = it.paymentMethod,
            upiRef = it.upiRef,
            note = it.note,
        )
    }

/** CSV text for the filtered rows through the ported CsvBuild. */
fun ledgerCsv(rows: List<FilterableTransaction>): String =
    CsvBuild.buildTransactionsCsv(ledgerCsvRows(rows))

// ---- Batch delete --------------------------------------------------------

/** Honest outcome of a batch soft-delete: one count per id, never rounded up. */
data class BatchDeleteResult(val deleted: Int, val failed: Int)

/** Human summary of a batch delete, singular-aware. */
fun batchDeleteMessage(result: BatchDeleteResult): String {
    fun count(n: Int) = "$n transaction${if (n == 1) "" else "s"}"
    return when {
        result.deleted == 0 && result.failed == 0 -> "No transactions deleted."
        result.failed == 0 -> "Deleted ${count(result.deleted)}."
        result.deleted == 0 -> "Couldn't delete ${count(result.failed)}."
        else -> "Deleted ${result.deleted} · ${result.failed} failed."
    }
}
