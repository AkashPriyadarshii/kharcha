package io.kharcha.nativeapp.ui

import io.kharcha.logic.Breakdown
import io.kharcha.logic.BreakdownTxLike
import io.kharcha.logic.CategoryBreakdown
import io.kharcha.logic.CategoryBreakdownRow
import io.kharcha.logic.CategoryColors
import io.kharcha.logic.Money
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Pure helpers for the first Insights analytics slice, ported from
 * `app/(tabs)/insights.tsx` + `src/components/{WhereItWentList,
 * InsightsDonutCard,CategoryDetailSheet}.tsx`. No Compose imports, so every
 * rule is JVM-unit-testable.
 *
 * Two periods feed the slice, exactly like the JS route:
 * - the donut uses a trailing window selected by the Week/Month/Year tabs
 *   (`[nowMs - days*86_400_000, no upper bound)` in JS; kept here);
 * - "Where it went" and its drill-down sheet use the calendar month to date,
 *   half-open `[local month start, nowMs + 1)`.
 *
 * Aggregation reuses [Breakdown] instead of re-deriving its counting rules
 * (income, Transfer guards, deleted, invalid amounts, half-open range). That is
 * a deliberate divergence from the JS donut, which sums raw categories with a
 * looser filter; row totals, shares and the drill-down therefore always
 * reconcile with one another.
 *
 * Port notes:
 * - JS `Math.round` (donut %) -> `java.lang.Math.round`; the where-list share
 *   stays floored via BigInteger exactly like `buildCategoryBreakdown`.
 * - JS `Number.isSafeInteger` -> an explicit 2^53-1 range check.
 * - JS `String.prototype.trim` -> Kotlin `trim()`; Breakdown already returns
 *   trimmed category keys, and the only other input is a merchant label.
 * - QUIRK preserved: with more than 4 donut categories the JS route appends an
 *   aggregate "Other" row even when a real "Other" row is already in the top 4
 *   (duplicate legend key, ring segments can exceed 100%). [donutDisplayRows]
 *   keeps that shape for parity.
 */

const val INSIGHTS_STEALTH_MASK = "••••"

/** Rows past this count fold into one aggregate donut row (JS `TOP_COUNT` for the donut is 4). */
const val INSIGHTS_DONUT_TOP_COUNT = 4

/** Where-it-went renders this many rows individually before "Everything else". */
const val INSIGHTS_WHERE_TOP_COUNT = 6

/** Cap on mounted drill-down rows, mirroring the JS sheet. */
const val INSIGHTS_DETAIL_MAX_ROWS = 50

const val INSIGHTS_AGGREGATE_KEY = "__everything_else__"
const val INSIGHTS_UNCATEGORISED_LABEL = "Uncategorised"

private const val MS_PER_DAY = 86_400_000L
private const val MAX_SAFE_LONG = 9_007_199_254_740_991L

private val MONTH_YEAR: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val SHORT_DAY_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val DETAIL_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ENGLISH)

/** Donut period tabs; order/labels/day counts match the JS `PERIOD_OPTIONS`. */
enum class InsightsPeriod(val label: String, val days: Int) {
    WEEK("Week", 7),
    MONTH("Month", 30),
    YEAR("Year", 365),
}

/** Half-open window `[startMs, endExclusiveMs)`. */
data class InsightsWindow(val startMs: Long, val endExclusiveMs: Long)

/**
 * Trailing window for the donut: everything at or after the cutoff. JS applies
 * no upper bound, so future-dated rows count too; `Long.MAX_VALUE` keeps that.
 */
fun trailingInsightsWindow(nowMs: Long, days: Int): InsightsWindow =
    InsightsWindow(startMs = nowMs - days.toLong() * MS_PER_DAY, endExclusiveMs = Long.MAX_VALUE)

/** Calendar month to date: local month start (inclusive) to `nowMs + 1` (exclusive). */
fun monthToDateInsightsWindow(nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): InsightsWindow {
    val monthStartMs = Instant.ofEpochMilli(nowMs)
        .atZone(zoneId)
        .toLocalDate()
        .withDayOfMonth(1)
        .atStartOfDay(zoneId)
        .toInstant()
        .toEpochMilli()
    val endExclusive = if (nowMs == Long.MAX_VALUE) Long.MAX_VALUE else nowMs + 1
    return InsightsWindow(startMs = monthStartMs, endExclusiveMs = endExclusive)
}

fun insightsMonthLabel(nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
    MONTH_YEAR.format(Instant.ofEpochMilli(nowMs).atZone(zoneId))

/** `'10 Nov – 10 Dec 2026'`; the start year only appears when it differs (JS `formatWindowRange`). */
fun insightsWindowRange(startMs: Long, endMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
    val start = Instant.ofEpochMilli(startMs).atZone(zoneId)
    val end = Instant.ofEpochMilli(endMs).atZone(zoneId)
    val startYear = if (start.year == end.year) "" else " ${start.year}"
    return "${SHORT_DAY_MONTH.format(start)}$startYear – ${SHORT_DAY_MONTH.format(end)} ${end.year}"
}

/** `'Last 30 days · 10 Nov – 10 Dec 2026'` (JS `windowLabel`). */
fun insightsTrailingLabel(period: InsightsPeriod, nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
    val startMs = nowMs - period.days.toLong() * MS_PER_DAY
    return "Last ${period.days} days · ${insightsWindowRange(startMs, nowMs, zoneId)}"
}

/** Drill-down row date; the native app has no date-format preference yet, JS default DMY is used. */
fun insightsDetailDate(timestampMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String =
    DETAIL_DATE.format(Instant.ofEpochMilli(timestampMs).atZone(zoneId))

private fun isSafeInteger(value: Long): Boolean = value in -MAX_SAFE_LONG..MAX_SAFE_LONG

/**
 * Adds two paise values, clamping to [Long.MAX_VALUE]/[Long.MIN_VALUE] on
 * overflow instead of wrapping (same rule as `logic` LedgerDays.saturatingAdd).
 * Crafted ledger rows can sit near the Long boundary, so every aggregation here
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

/** Count accumulator: clamps to [Int.MAX_VALUE] instead of wrapping a tx count. */
private fun saturatingAdd(a: Int, b: Int): Int =
    (a.toLong() + b.toLong()).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

/** JS `Math.round((part / total) * 100)`; doubles on both sides, zero for an empty total. */
fun roundedSharePct(part: Long, total: Long): Long =
    if (total <= 0L) 0L else Math.round(part.toDouble() / total.toDouble() * 100.0)

/** Floored integer share via BigInteger, so shares never sum above 100. */
fun flooredSharePct(part: Long, total: Long): Long {
    if (!isSafeInteger(part) || !isSafeInteger(total) || total <= 0L || part < 0L) return 0L
    return BigInteger.valueOf(part)
        .multiply(BigInteger.valueOf(100L))
        .divide(BigInteger.valueOf(total))
        .toLong()
}

/** Display name for a category bucket: the uncategorised bucket is always labelled, never hidden. */
fun insightsCategoryLabel(category: String, isUncategorized: Boolean = false): String {
    val trimmed = category.trim()
    return if (isUncategorized || trimmed.isEmpty() || trimmed == "Other") {
        INSIGHTS_UNCATEGORISED_LABEL
    } else {
        trimmed
    }
}

/** One transaction as the analytics slice needs it (list + drill-down + Breakdown). */
data class InsightsTx(
    val id: Long,
    val merchant: String,
    val category: String,
    val amountPaise: Long,
    val isIncome: Boolean,
    val paymentMethod: String?,
    val isDeleted: Boolean,
    val timestampMs: Long,
)

/** Minimal drill-down row: what the sheet renders, nothing more. */
data class InsightsDetailTx(
    val id: Long,
    val merchant: String,
    val category: String,
    val amountPaise: Long,
    val timestampMs: Long,
)

/** Aggregates [txs] over [window] with the shared counting rules. */
fun insightsBreakdown(txs: List<InsightsTx>, window: InsightsWindow): CategoryBreakdown =
    Breakdown.buildCategoryBreakdown(
        txs = txs.map {
            BreakdownTxLike(
                amountPaise = it.amountPaise,
                isIncome = it.isIncome,
                category = it.category,
                paymentMethod = it.paymentMethod,
                isDeleted = it.isDeleted,
                timestampMs = it.timestampMs,
            )
        },
        fromMs = window.startMs,
        toMs = window.endExclusiveMs,
    )

/**
 * Groups the drill-down transactions into the same category buckets the list
 * shows. Each row is classified by running it through [Breakdown] alone, so the
 * sheet can never drift from the list's counting rules.
 */
fun insightsDetailMap(txs: List<InsightsTx>, window: InsightsWindow): Map<String, List<InsightsDetailTx>> {
    val byCategory = LinkedHashMap<String, MutableList<InsightsDetailTx>>()
    for (tx in txs) {
        val single = Breakdown.buildCategoryBreakdown(
            txs = listOf(
                BreakdownTxLike(
                    amountPaise = tx.amountPaise,
                    isIncome = tx.isIncome,
                    category = tx.category,
                    paymentMethod = tx.paymentMethod,
                    isDeleted = tx.isDeleted,
                    timestampMs = tx.timestampMs,
                ),
            ),
            fromMs = window.startMs,
            toMs = window.endExclusiveMs,
        )
        val category = single.rows.firstOrNull()?.category ?: continue
        byCategory.getOrPut(category) { mutableListOf() } += InsightsDetailTx(
            id = tx.id,
            merchant = tx.merchant,
            category = tx.category,
            amountPaise = tx.amountPaise,
            timestampMs = tx.timestampMs,
        )
    }
    return byCategory
}

/**
 * Donut display rows: the largest 4 categories, then a folded "Other" row for
 * the remainder (JS `displayCategories`). The fold is kept even when a real
 * "Other" row already sits in the top 4 - the JS quirk documented above.
 */
fun donutDisplayRows(rows: List<CategoryBreakdownRow>): List<CategoryBreakdownRow> {
    if (rows.size <= INSIGHTS_DONUT_TOP_COUNT) return rows
    val top = rows.take(INSIGHTS_DONUT_TOP_COUNT)
    val rest = rows.drop(INSIGHTS_DONUT_TOP_COUNT)
    return top + CategoryBreakdownRow(
        category = "Other",
        spendPaise = rest.fold(0L) { acc, row -> saturatingAdd(acc, row.spendPaise) },
        sharePctFloored = 0L,
        txCount = rest.fold(0) { acc, row -> saturatingAdd(acc, row.txCount) },
        isUncategorized = false,
    )
}

data class InsightsDonutRow(
    val category: String,
    val amountPaise: Long,
    val pct: Long,
    val color: String,
)

data class InsightsDonut(
    val rows: List<InsightsDonutRow> = emptyList(),
    val grandTotalPaise: Long = 0L,
)

/**
 * Builds the donut legend/ring rows in the JS order (largest first, then the
 * folded row). Colours come from the ported [CategoryColors] logic and are
 * stable per category regardless of row order.
 */
fun buildInsightsDonut(
    rows: List<CategoryBreakdownRow>,
    grandTotalPaise: Long,
    ringColors: List<String>,
    fallbackColor: String = "#888888",
): InsightsDonut = InsightsDonut(
    rows = donutDisplayRows(rows).map { row ->
        InsightsDonutRow(
            category = row.category,
            amountPaise = row.spendPaise,
            pct = roundedSharePct(row.spendPaise, grandTotalPaise),
            color = CategoryColors.getCategoryColor(row.category, ringColors, fallbackColor),
        )
    },
    grandTotalPaise = grandTotalPaise,
)

/** One rendered where-it-went row; [categories] is what a tap drills into. */
data class InsightsWhereRow(
    val key: String,
    val label: String,
    val spendPaise: Long,
    val sharePct: Long,
    val txCount: Int,
    val categories: List<String>,
    val isAggregate: Boolean = false,
)

data class InsightsWhereItWent(
    val rows: List<InsightsWhereRow> = emptyList(),
    val totalPaise: Long = 0L,
)

/**
 * "Where it went" rows: top 6 individually, the uncategorised bucket reserved
 * as its own row (excluded from the aggregate, no double count), then one
 * "Everything else" row whose share is recomputed floored from the aggregate.
 */
fun buildWhereItWent(
    breakdown: CategoryBreakdown,
    topCount: Int = INSIGHTS_WHERE_TOP_COUNT,
): InsightsWhereItWent {
    val rows = breakdown.rows
    if (rows.isEmpty()) return InsightsWhereItWent(emptyList(), breakdown.totalPaise)
    val total = breakdown.totalPaise

    fun display(row: CategoryBreakdownRow): InsightsWhereRow = InsightsWhereRow(
        key = row.category,
        label = insightsCategoryLabel(row.category, row.isUncategorized),
        spendPaise = row.spendPaise,
        sharePct = minOf(100L, row.sharePctFloored),
        txCount = row.txCount,
        categories = listOf(row.category),
    )

    val reservedIndex = rows.indexOfFirst { it.isUncategorized || it.category == "Other" }
    val reservedRow = if (reservedIndex >= topCount) rows[reservedIndex] else null
    val aggregateRows = rows.drop(topCount)
        .filterIndexed { index, _ -> topCount + index != reservedIndex }

    val displayRows = rows.take(topCount).map(::display).toMutableList()
    if (reservedRow != null) displayRows += display(reservedRow)
    if (aggregateRows.isNotEmpty()) {
        val spend = aggregateRows.fold(0L) { acc, row -> saturatingAdd(acc, row.spendPaise) }
        val count = aggregateRows.fold(0) { acc, row -> saturatingAdd(acc, row.txCount) }
        displayRows += InsightsWhereRow(
            key = INSIGHTS_AGGREGATE_KEY,
            label = "Everything else",
            spendPaise = spend,
            sharePct = minOf(100L, flooredSharePct(spend, total)),
            txCount = count,
            categories = aggregateRows.map { it.category },
            isAggregate = true,
        )
    }
    return InsightsWhereItWent(displayRows, total)
}

/** Drill-down sheet contents: newest first (timestamp desc, id desc tiebreak), capped. */
data class InsightsCategoryDetail(
    val title: String,
    val rows: List<InsightsDetailTx>,
    val totalCount: Int,
    val totalPaise: Long,
    val sharePctFloored: Long,
    val hasMore: Boolean,
)

fun buildCategoryDetail(
    title: String,
    categories: List<String>,
    txsByCategory: Map<String, List<InsightsDetailTx>>,
    periodTotalPaise: Long,
    maxRows: Int = INSIGHTS_DETAIL_MAX_ROWS,
): InsightsCategoryDetail {
    val all = categories
        .flatMap { txsByCategory[it].orEmpty() }
        .sortedWith(
            compareByDescending<InsightsDetailTx> { it.timestampMs }
                .thenByDescending { it.id },
        )
    val total = all.fold(0L) { acc, row -> saturatingAdd(acc, row.amountPaise) }
    return InsightsCategoryDetail(
        title = title,
        rows = all.take(maxRows),
        totalCount = all.size,
        totalPaise = total,
        sharePctFloored = flooredSharePct(total, periodTotalPaise),
        hasMore = all.size > maxRows,
    )
}

/** Drill-down row label: the merchant when present, otherwise the category. */
fun insightsDetailPrimaryLabel(merchant: String, category: String): String {
    val trimmed = merchant.trim()
    return if (trimmed.isEmpty()) insightsCategoryLabel(category) else trimmed
}

/** Single money boundary for this slice: stealth masks every figure. */
fun formatInsightsMoney(paise: Long, stealth: Boolean): String =
    if (stealth) INSIGHTS_STEALTH_MASK else Money.formatPaise(paise)

/** Nonzero amounts below 1% render `<1%`, never a misleading `0%`. */
fun insightsSharePctLabel(pct: Long, amountPaise: Long): String =
    if (pct == 0L && amountPaise > 0L) "<1%" else "$pct%"

/** TalkBack-friendly variant: a mask is read as words, not bullets. */
fun formatInsightsAmountLabel(paise: Long, stealth: Boolean): String =
    if (stealth) "hidden amount" else Money.formatPaise(paise)

// ---- Group-by, top merchants, spend trend ----

/** Individually rendered group-by rows; the remainder folds into one aggregate row. */
const val INSIGHTS_GROUP_TOP_COUNT = 8

/** Cap on the top-merchants spotlight. */
const val INSIGHTS_MERCHANT_TOP_COUNT = 5

const val INSIGHTS_GROUP_AGGREGATE_KEY = "__group_everything_else__"
const val INSIGHTS_UNKNOWN_MERCHANT = "Unknown merchant"

/** Longest day range the trend line expands day-by-day; longer ranges stay sparse. */
private const val MAX_TREND_DAYS = 366L

/** Which dimension the breakdown ranks by. */
enum class InsightsGroupBy(val label: String) {
    CATEGORY("Category"),
    MERCHANT("Merchant"),
    DAY("Day"),
}

/** One ranked breakdown row; [sharePctFloored] is the bar width, never above 100. */
data class InsightsGroupRow(
    val key: String,
    val label: String,
    val spendPaise: Long,
    val sharePctFloored: Long,
    val txCount: Int,
    val isAggregate: Boolean = false,
)

data class InsightsGrouped(
    val groupBy: InsightsGroupBy,
    val rows: List<InsightsGroupRow>,
    val totalPaise: Long,
)

/** One daily point on the spend trend line. */
data class InsightsTrendPoint(
    val dayStartMs: Long,
    val label: String,
    val spendPaise: Long,
)

/**
 * What a tapped ranked row asks the ledger to filter by. The shell does not
 * wire this yet: [InsightsScreen]'s `onOpenLedgerFilter` defaults to a no-op.
 */
data class InsightsLedgerFilter(
    val groupBy: InsightsGroupBy,
    val key: String,
    val label: String,
)

private fun InsightsTx.toBreakdownLike() = BreakdownTxLike(
    amountPaise = amountPaise,
    isIncome = isIncome,
    category = category,
    paymentMethod = paymentMethod,
    isDeleted = isDeleted,
    timestampMs = timestampMs,
)

/**
 * A row counts when the shared [Breakdown] rules accept it on its own - the same
 * per-row classification the drill-down map uses, so grouping can never drift
 * from the donut/where-list counting (income, Transfer guards, deleted, range).
 */
private fun countsTowardSpend(tx: InsightsTx, window: InsightsWindow): Boolean =
    Breakdown.buildCategoryBreakdown(
        txs = listOf(tx.toBreakdownLike()),
        fromMs = window.startMs,
        toMs = window.endExclusiveMs,
    ).rows.isNotEmpty()

private fun capGroupRows(
    rows: List<InsightsGroupRow>,
    totalPaise: Long,
    topCount: Int,
): List<InsightsGroupRow> {
    if (topCount <= 0 || rows.size <= topCount) return rows
    val top = rows.take(topCount)
    val rest = rows.drop(topCount)
    val spend = rest.fold(0L) { acc, row -> saturatingAdd(acc, row.spendPaise) }
    val count = rest.fold(0) { acc, row -> saturatingAdd(acc, row.txCount) }
    return top + InsightsGroupRow(
        key = INSIGHTS_GROUP_AGGREGATE_KEY,
        label = "Everything else",
        spendPaise = spend,
        sharePctFloored = minOf(100L, flooredSharePct(spend, totalPaise)),
        txCount = count,
        isAggregate = true,
    )
}

/**
 * Ranks spend over [window] by [groupBy]. Category reuses [Breakdown] verbatim;
 * merchant and day bucket the rows that pass the same per-row guard, then sort
 * spend desc with a label tiebreak. [topCount] caps the list and folds the tail
 * into one "Everything else" row.
 */
fun buildGroupedSpend(
    txs: List<InsightsTx>,
    window: InsightsWindow,
    groupBy: InsightsGroupBy,
    zoneId: ZoneId = ZoneId.systemDefault(),
    topCount: Int = INSIGHTS_GROUP_TOP_COUNT,
): InsightsGrouped {
    if (groupBy == InsightsGroupBy.CATEGORY) {
        val breakdown = insightsBreakdown(txs, window)
        val rows = breakdown.rows.map {
            InsightsGroupRow(
                key = it.category,
                label = insightsCategoryLabel(it.category, it.isUncategorized),
                spendPaise = it.spendPaise,
                sharePctFloored = minOf(100L, it.sharePctFloored),
                txCount = it.txCount,
            )
        }
        return InsightsGrouped(groupBy, capGroupRows(rows, breakdown.totalPaise, topCount), breakdown.totalPaise)
    }

    val totals = LinkedHashMap<String, LongArray>() // [0]=spend, [1]=count
    val labels = HashMap<String, String>()
    var totalPaise = 0L
    for (tx in txs) {
        if (!countsTowardSpend(tx, window)) continue
        val date = Instant.ofEpochMilli(tx.timestampMs).atZone(zoneId).toLocalDate()
        val key = when (groupBy) {
            InsightsGroupBy.MERCHANT -> tx.merchant.trim().ifEmpty { INSIGHTS_UNKNOWN_MERCHANT }
            InsightsGroupBy.DAY -> date.toString()
            InsightsGroupBy.CATEGORY -> continue
        }
        val label = when (groupBy) {
            InsightsGroupBy.MERCHANT -> key
            InsightsGroupBy.DAY -> SHORT_DAY_MONTH.format(date)
            InsightsGroupBy.CATEGORY -> continue
        }
        val acc = totals.getOrPut(key) { LongArray(2) }
        acc[0] = saturatingAdd(acc[0], tx.amountPaise)
        acc[1] = saturatingAdd(acc[1], 1L)
        labels[key] = label
        totalPaise = saturatingAdd(totalPaise, tx.amountPaise)
    }

    val rows = totals.entries.map { (key, acc) ->
        InsightsGroupRow(
            key = key,
            label = labels.getValue(key),
            spendPaise = acc[0],
            sharePctFloored = minOf(100L, flooredSharePct(acc[0], totalPaise)),
            txCount = acc[1].coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
        )
    }.sortedWith(
        compareByDescending<InsightsGroupRow> { it.spendPaise }.thenBy { it.label },
    )
    return InsightsGrouped(groupBy, capGroupRows(rows, totalPaise, topCount), totalPaise)
}

/** Top merchants over [window], no aggregate row - a pure spotlight of the leaders. */
fun buildTopMerchants(
    txs: List<InsightsTx>,
    window: InsightsWindow,
    topCount: Int = INSIGHTS_MERCHANT_TOP_COUNT,
): List<InsightsGroupRow> =
    buildGroupedSpend(txs, window, InsightsGroupBy.MERCHANT, topCount = Int.MAX_VALUE)
        .rows
        .take(topCount)

/**
 * Daily spend buckets over `[fromMs, toMs)`, in local time. Every day in the
 * range is emitted (zero-spend days keep the line continuous) unless the span
 * exceeds [MAX_TREND_DAYS], where only days with spend are kept to stay bounded.
 */
fun buildSpendTrend(
    txs: List<InsightsTx>,
    fromMs: Long,
    toMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): List<InsightsTrendPoint> {
    if (toMs <= fromMs) return emptyList()
    val window = InsightsWindow(fromMs, toMs)
    val startDate: LocalDate = Instant.ofEpochMilli(fromMs).atZone(zoneId).toLocalDate()
    val endExclusiveMs = if (toMs == Long.MIN_VALUE) toMs else toMs - 1
    val endDate: LocalDate = Instant.ofEpochMilli(endExclusiveMs).atZone(zoneId).toLocalDate()
    val spanDays = ChronoUnit.DAYS.between(startDate, endDate) + 1
    val sparse = spanDays > MAX_TREND_DAYS

    val spendByDay = HashMap<LocalDate, Long>()
    for (tx in txs) {
        if (!countsTowardSpend(tx, window)) continue
        val date = Instant.ofEpochMilli(tx.timestampMs).atZone(zoneId).toLocalDate()
        spendByDay[date] = saturatingAdd(spendByDay[date] ?: 0L, tx.amountPaise)
    }

    val points = ArrayList<InsightsTrendPoint>()
    var date = startDate
    while (!date.isAfter(endDate)) {
        val spend = spendByDay[date] ?: 0L
        if (!sparse || spend > 0L) {
            points += InsightsTrendPoint(
                dayStartMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli(),
                label = SHORT_DAY_MONTH.format(date),
                spendPaise = spend,
            )
        }
        date = date.plusDays(1L)
    }
    return points
}
