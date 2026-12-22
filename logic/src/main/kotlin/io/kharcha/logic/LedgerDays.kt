package io.kharcha.logic

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class DayGroupableTransaction(
    val id: Long,
    val timestampMs: Long,
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val paymentMethod: String? = null,
    val isDeleted: Boolean? = null,
    val deleted: Boolean? = null,
)

sealed interface LedgerDayRow {
    data class Header(
        val key: String,
        val dateMs: Long?,
        val daySpendPaise: Long,
    ) : LedgerDayRow

    data class Tx(
        val tx: DayGroupableTransaction,
        val isFirstInGroup: Boolean,
        val isLastInGroup: Boolean,
    ) : LedgerDayRow
}

/**
 * Port of src/utils/ledgerDays.ts (mechanical parity first).
 *
 * Day-grouped rows for the ledger list, newest-first. Input order is preserved
 * exactly (the caller sorts timestamp-desc before grouping); this util never
 * re-sorts. A header row is emitted at the first transaction seen for each local
 * calendar day, carrying that day's spend total precomputed over the whole
 * input, so same-day transactions share a single header.
 *
 * Parity notes vs the JS oracle:
 *  - Days are LOCAL calendar days ([ZoneId.systemDefault]), exactly
 *    `new Date(ms).getFullYear()/getMonth()/getDate()`.
 *  - JS Date range: outside +/-8.64e15 ms `new Date(ms)` is Invalid Date, so the
 *    key is "header:NaN-NaN-NaN" (String(NaN).padStart(2, '0') is "NaN") and
 *    `dateMs` is NaN. Kotlin's Long cannot hold NaN, so [LedgerDayRow.Header.dateMs]
 *    is null there (documented representational mapping, no JS test covers it).
 *  - `new Date(year, month, day)` is reproduced by [localMidnightMs], including
 *    the JS year 0..99 -> 1900+year constructor quirk and DST gap/overlap
 *    resolution via `atStartOfDay` (same convention as Forecast/SpendingCalendar).
 *  - No string normalization: category/paymentMethod are compared raw, so
 *    JsCompat.trimJs is not applicable here. No locale-sensitive formatting is
 *    used (pad2 is plain decimal), so Locale.ROOT never comes into play.
 *  - Map/Set key order: insertion order is kept (LinkedHashMap/LinkedHashSet),
 *    but the output order is driven entirely by the input loop, never by map
 *    iteration.
 *  - Sort stability: irrelevant by construction, nothing is sorted.
 *  - Paise sums use Long: exact past 2^53 where JS doubles round, and a sum
 *    past the Long range saturates at [Long.MAX_VALUE]/[Long.MIN_VALUE] via
 *    [saturatingAdd] instead of wrapping (JS would go to a double).
 *  - A day with only excluded rows still gets a header with zero spend.
 */
private const val MAX_JS_DATE_MS = 8_640_000_000_000_000L

private val ledgerDaysZone: ZoneId get() = ZoneId.systemDefault()

private fun pad2(value: Int): String = value.toString().padStart(2, '0')

/** Local date for JS `new Date(ms)`, or null where JS is Invalid Date. */
private fun localDateOrNull(ms: Long): LocalDate? {
    if (ms < -MAX_JS_DATE_MS || ms > MAX_JS_DATE_MS) return null
    return try {
        Instant.ofEpochMilli(ms).atZone(ledgerDaysZone).toLocalDate()
    } catch (_: RuntimeException) {
        null
    }
}

/** JS `new Date(year, monthIndex, day).getTime()`, or null where that is Invalid Date. */
private fun localMidnightMs(year: Int, monthIndex: Int, day: Int): Long? {
    val y = if (year in 0..99) year + 1900 else year // JS Date constructor quirk
    return try {
        val ms = LocalDate.of(y, monthIndex + 1, day)
            .atStartOfDay(ledgerDaysZone).toInstant().toEpochMilli()
        if (ms < -MAX_JS_DATE_MS || ms > MAX_JS_DATE_MS) null else ms
    } catch (_: RuntimeException) {
        null
    }
}

private data class DayKey(val key: String, val dateMs: Long?)

private fun dayKeyOf(timestampMs: Long): DayKey {
    val date = localDateOrNull(timestampMs)
        ?: return DayKey("header:NaN-NaN-NaN", null)
    return DayKey(
        key = "header:${date.year}-${pad2(date.monthValue)}-${pad2(date.dayOfMonth)}",
        dateMs = localMidnightMs(date.year, date.monthValue - 1, date.dayOfMonth),
    )
}

/**
 * Builds header/tx rows, one header per local day (first-seen order), with the
 * precomputed day spend and group edges on every tx row.
 */
fun buildDayRows(txs: List<DayGroupableTransaction>): List<LedgerDayRow> {
    val daySpendByKey = LinkedHashMap<String, Long>()
    for (tx in txs) {
        if (tx.isDeleted == true || tx.deleted == true || tx.isIncome ||
            tx.category == "Transfer" || tx.paymentMethod == "TRANSFER"
        ) {
            continue
        }
        val key = dayKeyOf(tx.timestampMs).key
        daySpendByKey[key] = saturatingAdd(daySpendByKey[key] ?: 0L, tx.amountPaise)
    }

    val rows = ArrayList<LedgerDayRow>()
    val seenDays = LinkedHashSet<String>()
    for (tx in txs) {
        val day = dayKeyOf(tx.timestampMs)
        if (seenDays.add(day.key)) {
            rows.add(LedgerDayRow.Header(day.key, day.dateMs, daySpendByKey[day.key] ?: 0L))
        }
        rows.add(LedgerDayRow.Tx(tx, isFirstInGroup = false, isLastInGroup = false))
    }
    // M5: precompute day-group edges so renderItem never indexes the full row
    // array. Edge rule is exactly the old derivation: first = index 0 or
    // previous row is a header; last = final index or next row is a header.
    return rows.mapIndexed { i, row ->
        if (row is LedgerDayRow.Tx) {
            row.copy(
                isFirstInGroup = i == 0 || rows[i - 1] is LedgerDayRow.Header,
                isLastInGroup = i == rows.size - 1 || rows[i + 1] is LedgerDayRow.Header,
            )
        } else {
            row
        }
    }
}

/**
 * Adds two paise values, clamping to [Long.MAX_VALUE]/[Long.MIN_VALUE] on
 * overflow instead of wrapping. JS sums are doubles that never wrap; a Long
 * sum past 2^63 would flip sign, so saturation is the closest mapping.
 */
private fun saturatingAdd(a: Long, b: Long): Long {
    val sum = a + b
    // Overflow iff both operands share a sign opposite to the result's.
    return if (((a xor sum) and (b xor sum)) < 0L) {
        if (a < 0L) Long.MIN_VALUE else Long.MAX_VALUE
    } else {
        sum
    }
}
