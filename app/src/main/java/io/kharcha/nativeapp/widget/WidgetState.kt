package io.kharcha.nativeapp.widget

import io.kharcha.logic.CategoryBudgets
import io.kharcha.logic.Money
import java.time.Instant
import java.time.ZoneId

/**
 * Pure state + text for the RemoteViews widgets.
 *
 * No Android imports: everything here is JVM-testable (see WidgetStateTest).
 * The widget providers/worker (WidgetPass) only load data, hand it to these
 * functions and push the strings into RemoteViews.
 */

/** A transaction flattened to what a widget renders. */
data class WidgetTx(
    val id: Long,
    val merchant: String,
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val paymentMethod: String?,
    val isDeleted: Boolean,
    val timestampMs: Long,
)

/** Local-day window, end exclusive. */
data class DayRange(val startMs: Long, val endMsExclusive: Long)

/** One active budget's current-cycle reading (see BudgetRollover.computeEffectiveBudget). */
data class WidgetBudgetSlice(val spentPaise: Long, val limitPaise: Long)

data class SummaryWidgetState(
    val todaySpendPaise: Long,
    val budget: WidgetBudgetSlice,
) {
    val hasBudget: Boolean get() = budget.limitPaise > 0L
    val budgetPercent: Int get() = budgetRingPercent(budget.spentPaise, budget.limitPaise)
}

/** Same bullet string everywhere so a masked widget never leaks a digit count. */
const val MASKED_AMOUNT: String = "••••"

const val RECENT_WIDGET_LIMIT: Int = 3

// ---- Formatting ----

fun widgetAmount(paise: Long, stealth: Boolean, showPlus: Boolean = false): String =
    if (stealth) MASKED_AMOUNT else Money.formatPaise(paise, showPlus)

/** Widget headlines are whole rupees: paise precision is noise at a glance. */
fun widgetWholeAmount(paise: Long, stealth: Boolean): String =
    if (stealth) MASKED_AMOUNT else Money.formatPaiseWhole(paise)

fun todaySpendText(state: SummaryWidgetState, stealth: Boolean): String =
    widgetAmount(state.todaySpendPaise, stealth)

/**
 * Ring caption. Stealth wins over "no budget": with amounts hidden, naming the
 * budget state is still fine, but the amounts never appear.
 */
fun summaryBudgetText(state: SummaryWidgetState, stealth: Boolean): String {
    if (!state.hasBudget) return "No budget set"
    if (stealth) return "Budget hidden"
    return "${state.budgetPercent}% · ${widgetWholeAmount(state.budget.spentPaise, false)} of " +
        widgetWholeAmount(state.budget.limitPaise, false)
}

fun recentMerchant(tx: WidgetTx): String = tx.merchant.trim().ifEmpty { "Unknown" }

fun recentAmountText(tx: WidgetTx, stealth: Boolean): String =
    widgetAmount(tx.amountPaise, stealth, showPlus = tx.isIncome)

fun recentEmptyText(): String = "No transactions yet"

// ---- Ledger reads ----

/**
 * The counted-expense predicate budgets already use: live, positive,
 * non-income, non-transfer. The widget's "today" figure must match what the
 * budget ring counts, otherwise the two numbers on one widget disagree.
 */
fun isCountedExpense(tx: WidgetTx): Boolean =
    !tx.isDeleted &&
        !tx.isIncome &&
        tx.amountPaise > 0L &&
        tx.category.trim() != "Transfer" &&
        tx.paymentMethod != "TRANSFER"

/** Sum of counted expenses in [startMs, endMsExclusive), saturating on overflow. */
fun spendInRange(txs: List<WidgetTx>, startMs: Long, endMsExclusive: Long): Long {
    var sum = 0L
    for (tx in txs) {
        if (!isCountedExpense(tx)) continue
        if (tx.timestampMs < startMs || tx.timestampMs >= endMsExclusive) continue
        sum = saturatedAdd(sum, tx.amountPaise)
    }
    return sum
}

/** Local midnight-to-midnight window; an unrepresentable instant yields an empty range. */
fun dayRange(nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): DayRange = try {
    val date = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
    DayRange(
        startMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli(),
        endMsExclusive = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli(),
    )
} catch (_: RuntimeException) {
    DayRange(nowMs, nowMs)
}

fun todaySpendPaise(txs: List<WidgetTx>, nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): Long {
    val range = dayRange(nowMs, zoneId)
    return spendInRange(txs, range.startMs, range.endMsExclusive)
}

/** Newest first, deleted rows dropped, capped at [limit]. */
fun recentTransactions(txs: List<WidgetTx>, limit: Int = RECENT_WIDGET_LIMIT): List<WidgetTx> =
    txs.filterNot { it.isDeleted }
        .sortedByDescending { it.timestampMs }
        .take(limit.coerceAtLeast(0))

// ---- Budget ring ----

/**
 * Clamped 0..100 bar percentage. Delegates to the already-tested
 * [CategoryBudgets] half-up oracle so the widget and the Plan screen cannot
 * disagree; a non-positive limit reads 0 (nothing to fill).
 */
fun budgetRingPercent(spentPaise: Long, limitPaise: Long): Int =
    CategoryBudgets.computeCategoryBudgetStatus(spentPaise, limitPaise).barPct.toInt()

/** Ring centre label. Clamped like the meter; stealth hides the number, never the state. */
fun ringPercentText(percent: Int, stealth: Boolean): String =
    if (stealth) MASKED_AMOUNT else "${percent.coerceIn(0, 100)}%"

/**
 * Ring caption under the circle. Same precedence as [summaryBudgetText]:
 * "no budget" is a fact worth naming even when amounts are hidden.
 */
fun budgetRingCaption(slice: WidgetBudgetSlice, stealth: Boolean): String {
    if (slice.limitPaise <= 0L) return "No budget set"
    if (stealth) return "Budget hidden"
    return "${widgetWholeAmount(slice.spentPaise, false)} of " +
        widgetWholeAmount(slice.limitPaise, false)
}

/** Sums active slices; non-positive limits are ignored so empty budgets stay empty. */
fun aggregateBudgets(slices: List<WidgetBudgetSlice>): WidgetBudgetSlice {
    var spent = 0L
    var limit = 0L
    for (slice in slices) {
        if (slice.limitPaise <= 0L) continue
        spent = saturatedAdd(spent, slice.spentPaise.coerceAtLeast(0L))
        limit = saturatedAdd(limit, slice.limitPaise)
    }
    return WidgetBudgetSlice(spent, limit)
}

// ---- Widget ids ----

/**
 * Normalizes an AppWidgetManager id array: null -> empty, drops non-positive
 * ids and duplicates while keeping first-seen order (update order stays stable).
 */
fun widgetIds(raw: IntArray?): List<Int> {
    if (raw == null) return emptyList()
    val seen = LinkedHashSet<Int>()
    for (id in raw) {
        if (id > 0) seen.add(id)
    }
    return seen.toList()
}

// ---- Internals ----

private fun saturatedAdd(a: Long, b: Long): Long = try {
    Math.addExact(a, b)
} catch (_: ArithmeticException) {
    Long.MAX_VALUE
}
