package io.kharcha.logic

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

enum class LedgerFilterId { ALL, DEBIT, INCOME, TRANSFER, RUPAY, LITE, REVIEW, UNSORTED }

enum class LedgerSortKey { NEWEST, OLDEST, AMOUNT_DESC, AMOUNT_ASC, NAME }

data class FilterableTransaction(
    val id: Long,
    val merchant: String,
    val category: String,
    val amountPaise: Long,
    val isIncome: Boolean,
    val paymentMethod: String? = null,
    val needsReview: Boolean = false,
    val isDeleted: Boolean = false,
    val timestampMs: Long? = null,
    val note: String? = null,
    val upiRef: String? = null,
)

private val LEDGER_DATE_KEY_RE = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")

/** JS `isUnsortedTx` (`src/utils/unsorted.ts`): an expense that still needs a category. */
fun isUnsortedTx(tx: FilterableTransaction): Boolean {
    if (tx.isIncome || tx.isDeleted) return false
    if (tx.category == "Transfer" || tx.paymentMethod == "TRANSFER") return false
    return tx.category == "Other" || tx.needsReview
}

/**
 * Parses a local-date key (`YYYY-MM-DD`, the calendar screen's `dateKeyLocal` format)
 * to local-midnight ms. Returns null for any malformed/impossible key (incl. overflow
 * dates like 2026-02-31) so callers can treat it as "no date".
 */
fun parseLedgerDateKey(key: String?): Long? {
    if (key.isNullOrEmpty()) return null
    val m = LEDGER_DATE_KEY_RE.matchEntire(key) ?: return null
    val year = m.groupValues[1].toIntOrNull() ?: return null
    if (year < 100) return null
    val month = m.groupValues[2].toIntOrNull() ?: return null
    val day = m.groupValues[3].toIntOrNull() ?: return null
    val date = try {
        LocalDate.of(year, month, day)
    } catch (_: Exception) {
        return null
    }
    return date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
}

private fun formatPaiseAsSearchAmount(amountPaise: Long): String {
    if (amountPaise % 100L == 0L) return (amountPaise / 100L).toString()
    return JsCompat.jsNumberToString(amountPaise / 100.0)
}

/** Filters transactions by chip category and multi-token search query. */
fun filterTransactions(
    transactions: List<FilterableTransaction>,
    query: String,
    activeFilter: LedgerFilterId,
    category: String? = null,
    dateKey: String? = null,
): List<FilterableTransaction> {
    val trimmed = JsCompat.collapseWhitespace(query).lowercase(Locale.ROOT)
    val tokens = if (trimmed.isEmpty()) emptyList() else trimmed.split(' ').filter { it.isNotEmpty() }
    val zone = ZoneId.systemDefault()
    val dateMs = parseLedgerDateKey(dateKey)
    return transactions.filter { t ->
        if (dateMs != null) {
            val ts = t.timestampMs ?: return@filter false
            val start = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
                .atStartOfDay(zone).toInstant().toEpochMilli()
            if (start != dateMs) return@filter false
        }
        if (!category.isNullOrEmpty() && t.category != category) return@filter false
        if (activeFilter == LedgerFilterId.DEBIT && t.isIncome) return@filter false
        if (activeFilter == LedgerFilterId.INCOME && !t.isIncome) return@filter false
        if (activeFilter == LedgerFilterId.TRANSFER && t.category != "Transfer") return@filter false
        if (activeFilter == LedgerFilterId.RUPAY && t.paymentMethod != "RUPAY_CC") return@filter false
        if (activeFilter == LedgerFilterId.LITE && t.paymentMethod != "UPI_LITE") return@filter false
        if (activeFilter == LedgerFilterId.REVIEW && !t.needsReview) return@filter false
        if (activeFilter == LedgerFilterId.UNSORTED && !isUnsortedTx(t)) return@filter false
        if (tokens.isEmpty()) return@filter true
        val amt = formatPaiseAsSearchAmount(t.amountPaise)
        val hay = "${t.merchant} ${t.category} ${t.note ?: ""} ${t.upiRef ?: ""} $amt".lowercase(Locale.ROOT)
        tokens.all { tok -> hay.contains(tok) }
    }
}

/** Returns a sorted copy of transactions; input is not mutated. Stable on ties. */
fun sortTransactions(
    transactions: List<FilterableTransaction>,
    key: LedgerSortKey,
): List<FilterableTransaction> {
    val copy = transactions.toMutableList()
    when (key) {
        LedgerSortKey.OLDEST -> copy.sortBy { it.timestampMs ?: 0L }
        LedgerSortKey.AMOUNT_DESC -> copy.sortByDescending { it.amountPaise }
        LedgerSortKey.AMOUNT_ASC -> copy.sortBy { it.amountPaise }
        LedgerSortKey.NAME -> {
            copy.sortWith { a, b -> JsCompat.localeCompare(a.merchant, b.merchant) }
        }
        LedgerSortKey.NEWEST -> copy.sortByDescending { it.timestampMs ?: 0L }
    }
    return copy
}

/** Prunes selected IDs that are no longer present in the visible transaction list. */
fun reconcileSelectedIds(
    prev: Set<Long>,
    visibleTransactions: List<FilterableTransaction>,
): Set<Long> {
    if (prev.isEmpty()) return prev
    val visibleIds = visibleTransactions.mapTo(HashSet(visibleTransactions.size)) { it.id }
    if (prev.all { it in visibleIds }) return prev
    return prev.filterTo(LinkedHashSet()) { it in visibleIds }
}
