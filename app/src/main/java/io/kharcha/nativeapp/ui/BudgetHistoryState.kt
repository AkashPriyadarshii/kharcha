package io.kharcha.nativeapp.ui

import io.kharcha.data.BudgetRow
import io.kharcha.logic.BudgetRollover
import io.kharcha.logic.BudgetTrafficStatus
import io.kharcha.logic.BudgetUsage
import io.kharcha.logic.BudgetWindow
import io.kharcha.logic.BudgetWindows
import io.kharcha.logic.EffectiveBudgetRowLike
import io.kharcha.logic.EffectiveBudgetTxLike
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure state for the budget history drill-down.
 *
 * No Compose imports, so every rule is JVM-unit-testable. The math is not
 * re-derived here: cycle windows come from [BudgetWindows.budgetWindowFor],
 * per-cycle spent/carry/effective limit from [BudgetRollover.computeEffectiveBudget]
 * and the traffic reading from [BudgetWindows.budgetUsage]. This file only walks
 * the windows backwards and shapes the rows.
 *
 * A past cycle is probed 1ms before its end: the ported effective-budget math
 * then treats the whole window as elapsed (full spend, no "near limit" warning)
 * while still computing the single-step rollover carry from the cycle before it.
 * The current cycle is probed at [nowMs], so it is partial exactly like Plan.
 */

/** How many cycles the drill-down shows by default (current cycle first). */
const val DEFAULT_BUDGET_HISTORY_CYCLES: Int = 6

/** One cycle of a budget's history, already resolved through the ported helpers. */
data class BudgetCycleRow(
    val startMs: Long,
    val endMsExclusive: Long,
    val label: String,
    val spentPaise: Long,
    val limitPaise: Long,
    val carryPaise: Long?,
    val pctFloored: Long,
    val barPct: Long,
    val status: BudgetTrafficStatus,
    val isCurrent: Boolean,
)

/**
 * Newest-first cycle history for one budget, capped at [cycleCount].
 *
 * - Windows are generated with [BudgetWindows.budgetWindowFor] by stepping
 *   `window.startMs - 1` backwards, so month boundaries and the 1..28 cycle-day
 *   contract (including short Februaries) are exactly the ported oracle's.
 * - The walk stops at the budget's creation: a cycle that ended at or before
 *   [BudgetRow.createdAtMs] was never this budget's cycle.
 * - A cycle the ported math cannot resolve (invalid row, unsafe carry sum, ...)
 *   ends the walk instead of fabricating a row.
 * - [cycleDay] defaults to the row's stored day but is a parameter so the screen
 *   can preview another day; a day the helper rejects (0, 29..31, ...) yields an
 *   empty history rather than a silently clamped one.
 */
fun budgetCycleHistory(
    budget: BudgetRow,
    transactions: List<PlanTx>,
    nowMs: Long,
    cycleDay: Long = budget.cycleStartDay,
    cycleCount: Int = DEFAULT_BUDGET_HISTORY_CYCLES,
): List<BudgetCycleRow> {
    if (cycleCount <= 0) return emptyList()
    // The ported helper owns the valid range; keep the Long -> Int step exact so
    // a huge cycle day cannot truncate into a valid one.
    val day = cycleDay.toInt().takeIf { it.toLong() == cycleDay } ?: return emptyList()
    val currentWindow = BudgetWindows.budgetWindowFor(nowMs, day) ?: return emptyList()
    val row = EffectiveBudgetRowLike(
        category = budget.category,
        basePaise = budget.basePaise,
        rolloverEnabled = budget.rolloverEnabled,
        cycleStartDay = day,
        createdAtMs = budget.createdAtMs,
    )
    val txLikes = transactions.map {
        EffectiveBudgetTxLike(
            amountPaise = it.amountPaise,
            isIncome = it.isIncome,
            category = it.category,
            paymentMethod = it.paymentMethod,
            isDeleted = it.isDeleted,
            timestampMs = it.timestampMs,
        )
    }

    val rows = mutableListOf<BudgetCycleRow>()
    var window: BudgetWindow? = currentWindow
    while (rows.size < cycleCount) {
        val cycle = window ?: break
        if (cycle.endMsExclusive <= budget.createdAtMs) break
        val isCurrent = nowMs >= cycle.startMs && nowMs < cycle.endMsExclusive
        val probeMs = if (isCurrent) nowMs else cycle.endMsExclusive - 1
        val effective = BudgetRollover.computeEffectiveBudget(row, txLikes, probeMs) ?: break
        val usage = BudgetWindows.budgetUsage(
            effective.spentPaise,
            effective.effectiveLimitPaise,
            effective.elapsedMs,
            effective.windowMs,
        )
        val pctFloored = usage?.pctFloored ?: 0L
        rows += BudgetCycleRow(
            startMs = cycle.startMs,
            endMsExclusive = cycle.endMsExclusive,
            label = budgetCycleLabel(cycle.startMs, cycle.endMsExclusive),
            spentPaise = effective.spentPaise,
            limitPaise = effective.effectiveLimitPaise,
            carryPaise = if (budget.rolloverEnabled) effective.carryPaise else null,
            pctFloored = pctFloored,
            barPct = pctFloored.coerceIn(0L, 100L),
            status = budgetCycleStatus(usage),
            isCurrent = isCurrent,
        )
        window = BudgetWindows.budgetWindowFor(cycle.startMs - 1, day)
    }
    return rows
}

/** Traffic reading for one cycle: over beats warn beats ok, unavailable reads ok. */
fun budgetCycleStatus(usage: BudgetUsage?): BudgetTrafficStatus = when {
    usage == null -> BudgetTrafficStatus.OK
    usage.isOver -> BudgetTrafficStatus.OVER
    usage.warn -> BudgetTrafficStatus.WARN
    else -> BudgetTrafficStatus.OK
}

fun budgetCycleStatusLabel(status: BudgetTrafficStatus): String = when (status) {
    BudgetTrafficStatus.OK -> "Within limit"
    BudgetTrafficStatus.WARN -> "Near limit"
    BudgetTrafficStatus.OVER -> "Over limit"
}

private val CYCLE_LABEL_DATE: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/**
 * Half-open window as an inclusive date range: the last shown day is
 * `endMsExclusive - 1ms`, so a cycle ending at midnight never names the next
 * month. Years are appended only when the range actually crosses one.
 */
fun budgetCycleLabel(startMs: Long, endMsExclusive: Long): String {
    val zone: ZoneId = ZoneId.systemDefault()
    val start = Instant.ofEpochMilli(startMs).atZone(zone)
    val last = Instant.ofEpochMilli(endMsExclusive - 1).atZone(zone)
    val startText = start.format(CYCLE_LABEL_DATE)
    val lastText = last.format(CYCLE_LABEL_DATE)
    return if (start.year == last.year) {
        "$startText – $lastText"
    } else {
        "$startText ${start.year} – $lastText ${last.year}"
    }
}
