package io.kharcha.nativeapp.ui

import io.kharcha.data.GoalRow
import io.kharcha.logic.GoalContributionView
import io.kharcha.logic.GoalInput
import io.kharcha.logic.GoalProgresses

/**
 * Pure helpers for the goal detail screen. Contributions are the transactions
 * a goal already links (`GoalRow.linkedTxIds`) - the goal model has no separate
 * ledger, so this never invents a second source of truth. No Compose imports,
 * so every rule here is JVM-unit-testable.
 */

/** One linked transaction as the detail history sees it. */
data class GoalContribution(
    val txId: String,
    val label: String,
    val category: String,
    val amountPaise: Long,
    val timestampMs: Long,
    /** False for a future-dated link: shown in history, not yet in progress. */
    val counted: Boolean,
)

/**
 * Live, non-transfer expense with a positive amount - the same shape the
 * picker and progress math accept. Timestamp is handled separately so a
 * future-dated link stays visible (and unlinkable) in history.
 */
private fun isGoalContributionTx(tx: PlanTx): Boolean =
    !tx.isIncome &&
        !tx.isDeleted &&
        tx.category != "Transfer" &&
        tx.paymentMethod != "TRANSFER" &&
        tx.amountPaise > 0L

/**
 * Contributions for one goal in link order, deduped like the sanitizer.
 * Unknown ids (transaction gone) and rows that can never count are skipped.
 */
fun goalContributions(
    goal: GoalRow,
    txById: Map<String, PlanTx>,
    nowMs: Long,
): List<GoalContribution> {
    val seen = HashSet<String>()
    val out = mutableListOf<GoalContribution>()
    for (txId in goal.linkedTxIds) {
        if (!seen.add(txId)) continue
        val tx = txById[txId] ?: continue
        if (!isGoalContributionTx(tx)) continue
        out += GoalContribution(
            txId = txId,
            label = tx.merchant.ifBlank { tx.category },
            category = tx.category,
            amountPaise = tx.amountPaise,
            timestampMs = tx.timestampMs,
            counted = tx.timestampMs <= nowMs,
        )
    }
    return out
}

/** Newest first; ties break on tx id so the list is deterministic. */
fun goalContributionHistory(
    goal: GoalRow,
    txById: Map<String, PlanTx>,
    nowMs: Long,
): List<GoalContribution> =
    goalContributions(goal, txById, nowMs)
        .sortedWith(compareByDescending<GoalContribution> { it.timestampMs }.thenBy { it.txId })

/** Progress numbers the detail header shows, computed by the shared goal math. */
data class GoalDetailSummary(
    val savedPaise: Long,
    val targetPaise: Long,
    val remainingPaise: Long,
    val pctFloored: Long,
    val funded: Boolean,
    val contributionCount: Int,
)

fun goalDetailSummary(goal: GoalRow, txById: Map<String, PlanTx>, nowMs: Long): GoalDetailSummary {
    val contributions = goalContributions(goal, txById, nowMs).filter { it.counted }
    val progress = GoalProgresses.computeGoalProgress(
        GoalInput(
            targetPaise = goal.targetPaise,
            contributions = contributions.map {
                GoalContributionView(it.txId, it.amountPaise, it.timestampMs)
            },
        ),
        nowMs,
    )
    val remaining = progress?.remainingPaise ?: goal.targetPaise
    return GoalDetailSummary(
        savedPaise = progress?.savedPaise ?: 0L,
        targetPaise = goal.targetPaise,
        remainingPaise = remaining,
        pctFloored = progress?.pctFloored ?: 0L,
        funded = progress != null && remaining == 0L,
        contributionCount = contributions.size,
    )
}

/** Goal with one linked transaction removed; null when the id was not linked. */
fun goalWithoutContribution(goal: GoalRow, txId: String): GoalRow? {
    if (txId !in goal.linkedTxIds) return null
    return goal.copy(linkedTxIds = goal.linkedTxIds.filterNot { it == txId })
}

/** Deadline line for the detail header; null when the goal has no target date. */
fun goalDeadlineLabel(targetDateMs: Long?, nowMs: Long): String? {
    if (targetDateMs == null) return null
    val date = shortDateLabel(targetDateMs)
    val days = Math.round(
        (startOfDayMs(targetDateMs) - startOfDayMs(nowMs)).toDouble() / PLAN_DAY_MS.toDouble(),
    )
    return when {
        days < 0L -> "Target date passed · $date"
        days == 0L -> "Target date · today"
        else -> "Target date · $date · $days day${if (days == 1L) "" else "s"} left"
    }
}
