package io.kharcha.logic

import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class SpendingCalendarTx(
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val timestampMs: Long,
    val isDeleted: Boolean? = null,
    val paymentMethod: String? = null,
)

data class DailyTotal(val day: Int, val spentPaise: Long)

data class DailyTotals(val days: List<DailyTotal>, val maxSpentPaise: Long)

/**
 * Per-day spend totals for one local calendar month, plus spend intensity.
 *
 * Parity notes vs the JS oracle (spendingCalendar.ts):
 *  - Calendar months are LOCAL ([ZoneId.systemDefault]). `new Date(y, m, d)` is
 *    reproduced by [jsLocalDate]: month/day normalization, the JS year 0..99 ->
 *    1900+year constructor quirk, and DST gap/overlap resolution via
 *    `atStartOfDay` (same convention as [Forecast]/[HomeDelta]).
 *  - Outside the representable JS Date range (+/-8.64e15 ms) JS is Invalid Date
 *    (NaN). `ts < startMs || ts >= endMs` is then all-false, so an invalid month
 *    start/end does NOT filter rows; the day cell is missing instead
 *    (`days[day - 1]` undefined) and the row is skipped. The null checks below
 *    keep exactly those NaN-comparison semantics.
 *  - `daysInMonth` is `new Date(y, m + 1, 0).getDate()`; when that Date is
 *    Invalid, `Array.from({ length: NaN })` is `[]`, so every row is skipped.
 *  - `Number.isFinite(amountPaise/timestampMs)` cannot trigger: both are Long
 *    (NaN/Infinity unrepresentable; listed in SpendingCalendarTest).
 *  - Paise sums accumulate exactly (BigInteger) and saturate to Long on output;
 *    JS doubles lose precision past 2^53 instead (documented divergence,
 *    unreachable for real paise data). `maxSpentPaise` is the max of the exact
 *    running sums, which for strictly positive amounts equals the max final day.
 *  - No string normalization: category/paymentMethod are compared raw (no trim).
 *  - `spendIntensity` uses `Math.ceil`, never round/floor, and returns 0 when
 *    either input is <= 0 (division by zero guarded).
 */
object SpendingCalendar {
    private const val MAX_JS_DATE_MS = 8_640_000_000_000_000L

    private val zone: ZoneId get() = ZoneId.systemDefault()

    private val LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE)
    private val LONG_MIN = BigInteger.valueOf(Long.MIN_VALUE)

    private fun BigInteger.toLongSaturated(): Long = when {
        this > LONG_MAX -> Long.MAX_VALUE
        this < LONG_MIN -> Long.MIN_VALUE
        else -> toLong()
    }

    /** Local date for JS `new Date(ms)`, or null where JS is Invalid Date. */
    private fun localDate(ms: Long): LocalDate? {
        if (ms < -MAX_JS_DATE_MS || ms > MAX_JS_DATE_MS) return null
        return try {
            Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        } catch (_: RuntimeException) {
            null
        }
    }

    /**
     * Date part of JS `new Date(year, monthIndex, day)`: monthIndex may overflow
     * any range and day 0 means the last day of the previous month.
     */
    private fun jsLocalDate(year: Int, monthIndex: Long, day: Int): LocalDate? {
        val y = if (year in 0..99) year + 1900 else year // JS Date constructor quirk
        return try {
            LocalDate.of(y, 1, 1).plusMonths(monthIndex).plusDays((day - 1).toLong())
        } catch (_: RuntimeException) {
            null
        }
    }

    /** JS local-midnight time value, or null where JS is Invalid Date. */
    private fun localMidnightMs(date: LocalDate): Long? = try {
        val ms = date.atStartOfDay(zone).toInstant().toEpochMilli()
        if (ms < -MAX_JS_DATE_MS || ms > MAX_JS_DATE_MS) null else ms
    } catch (_: RuntimeException) {
        null
    }

    fun computeDailyTotals(txs: List<SpendingCalendarTx>, year: Int, month: Int): DailyTotals {
        val lastDay = jsLocalDate(year, month.toLong() + 1, 0)
        val daysInMonth = if (lastDay != null && localMidnightMs(lastDay) != null) lastDay.dayOfMonth else 0
        val startMs = jsLocalDate(year, month.toLong(), 1)?.let(::localMidnightMs)
        val endMs = jsLocalDate(year, month.toLong() + 1, 1)?.let(::localMidnightMs)

        val sums = Array(daysInMonth) { BigInteger.ZERO }
        var maxSum = BigInteger.ZERO
        for (tx in txs) {
            if (tx.isIncome || tx.isDeleted == true) continue
            if (tx.category == "Transfer" || tx.paymentMethod == "TRANSFER") continue
            if (tx.amountPaise <= 0L) continue // Long is always finite: the JS isFinite check cannot trigger.
            // JS: both comparisons are false when startMs/endMs is NaN.
            if (startMs != null && tx.timestampMs < startMs) continue
            if (endMs != null && tx.timestampMs >= endMs) continue
            val day = localDate(tx.timestampMs)?.dayOfMonth ?: continue // Invalid Date -> getDate() NaN -> no cell.
            if (day < 1 || day > daysInMonth) continue
            val sum = sums[day - 1].add(BigInteger.valueOf(tx.amountPaise))
            sums[day - 1] = sum
            if (sum > maxSum) maxSum = sum
        }
        return DailyTotals(
            days = sums.mapIndexed { i, sum -> DailyTotal(i + 1, sum.toLongSaturated()) },
            maxSpentPaise = maxSum.toLongSaturated(),
        )
    }

    /** 0 = no spend; otherwise 1..3 by quartile of the month's biggest day. */
    fun spendIntensity(spentPaise: Long, maxSpentPaise: Long): Int {
        if (spentPaise <= 0L || maxSpentPaise <= 0L) return 0
        // JS is IEEE-754 double math: Math.ceil((spent / max) * 3).
        val level = kotlin.math.ceil((spentPaise.toDouble() / maxSpentPaise.toDouble()) * 3.0)
        return when {
            level <= 1.0 -> 1
            level == 2.0 -> 2
            else -> 3
        }
    }
}
