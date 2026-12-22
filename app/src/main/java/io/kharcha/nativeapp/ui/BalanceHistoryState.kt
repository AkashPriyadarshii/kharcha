package io.kharcha.nativeapp.ui

import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.Money
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure helpers for the balance-history screen.
 *
 * Balance is the running sum of signed ledger amounts (income positive,
 * expense negative) from the first day of the selected range. Days are local
 * calendar days, built with java.time exactly like the other ported day
 * helpers ([io.kharcha.logic.LedgerDays], [io.kharcha.logic.SpendingCalendar]):
 * `atStartOfDay(zone)` resolves DST gaps/overlaps, and tests pin
 * `ZoneOffset.UTC` so a day is always a fixed 24h.
 *
 * No Compose imports: every rule here is JVM-unit-testable.
 */

/** Range chips on the screen: 30 / 90 / 365 days ending today. */
enum class BalanceRange(val days: Int, val label: String) {
    DAYS_30(30, "30D"),
    DAYS_90(90, "90D"),
    DAYS_365(365, "1Y"),
}

/** Minimal transaction shape the balance math needs. */
data class BalanceHistoryTx(
    val amountPaise: Long,
    val isIncome: Boolean,
    val timestampMs: Long,
)

/** One local day: its net movement and the running balance at day end. */
data class BalanceDayBucket(
    val dayStartMs: Long,
    val netPaise: Long,
    val balancePaise: Long,
)

/** Result for one range: every day in the window, plus movement callouts. */
data class BalanceHistory(
    val rangeDays: Int,
    val buckets: List<BalanceDayBucket>,
    val totalPaise: Long,
    val biggestUp: BalanceDayBucket?,
    val biggestDown: BalanceDayBucket?,
    val hasTransactions: Boolean,
)

fun StoredTransaction.toBalanceHistoryTx(): BalanceHistoryTx =
    BalanceHistoryTx(
        amountPaise = amountPaise,
        isIncome = isIncome,
        timestampMs = timestampMs,
    )

/**
 * Adds two paise values, clamping to [Long.MAX_VALUE]/[Long.MIN_VALUE] on
 * overflow instead of wrapping (same rule as `logic` LedgerDays.saturatingAdd).
 * A crafted ledger can sit near the Long boundary, so every accumulation here
 * saturates rather than flipping sign.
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

/** Signed ledger amount: income adds, expense subtracts. `-Long.MIN_VALUE` saturates. */
fun signedBalancePaise(tx: BalanceHistoryTx): Long =
    if (tx.isIncome) tx.amountPaise else if (tx.amountPaise == Long.MIN_VALUE) Long.MAX_VALUE else -tx.amountPaise

/** Start of the local calendar day containing [timestampMs]. */
fun balanceDayStartMs(timestampMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
    Instant.ofEpochMilli(timestampMs)
        .atZone(zone)
        .toLocalDate()
        .atStartOfDay(zone)
        .toInstant()
        .toEpochMilli()

/**
 * Builds the per-day running balance for the last [rangeDays] calendar days
 * ending on [nowMs]'s local day (inclusive).
 *
 * - Every day in the window gets a bucket, so the chart line is continuous.
 * - Rows are sliced to `[start-of-first-day, start-of-tomorrow)`.
 * - [BalanceHistory.totalPaise] is the final running balance (net movement).
 * - [BalanceHistory.biggestUp]/[biggestDown] are the largest positive/negative
 *   single-day nets; ties keep the earlier day.
 */
fun balanceHistoryOf(
    txs: List<BalanceHistoryTx>,
    rangeDays: Int,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): BalanceHistory {
    val days = rangeDays.coerceAtLeast(1)
    val today: LocalDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val startDate: LocalDate = today.minusDays((days - 1).toLong())
    val startMs: Long = startDate.atStartOfDay(zone).toInstant().toEpochMilli()
    val endMs: Long = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    val dayStarts = LongArray(days) { index ->
        startDate.plusDays(index.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
    }
    val nets = LongArray(days)
    var counted = 0
    for (tx in txs) {
        if (tx.timestampMs < startMs || tx.timestampMs >= endMs) continue
        val txDate = Instant.ofEpochMilli(tx.timestampMs).atZone(zone).toLocalDate()
        val index = ChronoUnit.DAYS.between(startDate, txDate).toInt()
        if (index !in 0 until days) continue
        nets[index] = saturatingAdd(nets[index], signedBalancePaise(tx))
        counted++
    }

    var running = 0L
    var biggestUp: BalanceDayBucket? = null
    var biggestDown: BalanceDayBucket? = null
    val buckets = ArrayList<BalanceDayBucket>(days)
    for (index in 0 until days) {
        running = saturatingAdd(running, nets[index])
        val bucket = BalanceDayBucket(
            dayStartMs = dayStarts[index],
            netPaise = nets[index],
            balancePaise = running,
        )
        buckets += bucket
        if (nets[index] > 0 && (biggestUp == null || nets[index] > biggestUp.netPaise)) {
            biggestUp = bucket
        }
        if (nets[index] < 0 && (biggestDown == null || nets[index] < biggestDown.netPaise)) {
            biggestDown = bucket
        }
    }

    return BalanceHistory(
        rangeDays = days,
        buckets = buckets,
        totalPaise = running,
        biggestUp = biggestUp,
        biggestDown = biggestDown,
        hasTransactions = counted > 0,
    )
}

/** Short English day label ("22 Dec", optionally with the year). */
fun balanceDayLabel(
    dayStartMs: Long,
    includeYear: Boolean = false,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val date = Instant.ofEpochMilli(dayStartMs).atZone(zone).toLocalDate()
    val pattern = if (includeYear) "d MMM yyyy" else "d MMM"
    return date.format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH))
}

/**
 * Index of the chart point nearest [xPx], matching the canvas bucketing
 * (`index * plotWidth / (count - 1)`). Clamped to the ends, so a drag past the
 * left/right edge keeps the first/last point selected. Returns -1 when there is
 * nothing to select, and 0 for a single point or a zero-width plot.
 */
fun scrubIndex(xPx: Float, plotLeft: Float, plotWidth: Float, count: Int): Int {
    if (count <= 0) return -1
    if (count == 1 || plotWidth <= 0f) return 0
    val step = plotWidth / (count - 1)
    return ((xPx - plotLeft) / step).roundToInt().coerceIn(0, count - 1)
}

/**
 * Callout text for one scrubbed day: `22 Dec · ₹1,234` (stealth masks the
 * amount). Null when [index] is outside [points].
 */
fun scrubLabel(
    index: Int,
    points: List<BalanceDayBucket>,
    stealth: Boolean = false,
    includeYear: Boolean = false,
    zone: ZoneId = ZoneId.systemDefault(),
): String? {
    val bucket = points.getOrNull(index) ?: return null
    val date = balanceDayLabel(bucket.dayStartMs, includeYear, zone)
    val amount = if (stealth) "•••••" else Money.formatPaise(bucket.balancePaise)
    return "$date · $amount"
}
