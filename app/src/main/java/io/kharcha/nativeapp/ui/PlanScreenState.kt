package io.kharcha.nativeapp.ui

import io.kharcha.data.BudgetKind
import io.kharcha.data.BudgetRow
import io.kharcha.data.ChallengeRow
import io.kharcha.data.GoalRow
import io.kharcha.data.effectiveBudgets
import io.kharcha.logic.AccountKey
import io.kharcha.logic.BillCadence
import io.kharcha.logic.BillSchedule
import io.kharcha.logic.BudgetRollover
import io.kharcha.logic.BudgetWindows
import io.kharcha.logic.ChallengeDayKind
import io.kharcha.logic.Challenges
import io.kharcha.logic.ClassifyChallengeDaysInput
import io.kharcha.logic.EffectiveBudgetRowLike
import io.kharcha.logic.EffectiveBudgetTxLike
import io.kharcha.logic.GoalContributionView
import io.kharcha.logic.GoalInput
import io.kharcha.logic.GoalMonthlyPaceInput
import io.kharcha.logic.GoalProgresses
import io.kharcha.logic.Money
import io.kharcha.logic.TrackedBill
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Pure helpers for the Plan screen, a clean-room port of `app/plan.tsx`
 * (helpers) plus the mark-paid/skip slice of the JS store. No Compose imports,
 * so every rule here is JVM-unit-testable. Dates are local-calendar based like
 * the JS oracle: day boundaries come from the system zone, never fixed 24h.
 */

const val PLAN_DAY_MS: Long = 86_400_000L

private val SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

private val zone: ZoneId get() = ZoneId.systemDefault()

enum class PlanTab(val label: String) {
    BILLS("Bills"),
    BUDGETS("Budgets"),
    GOALS("Goals"),
    CHALLENGES("Challenges"),
}

// ---- Dates ----

fun startOfDayMs(ms: Long): Long =
    Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

/** Rounded whole-day difference, exactly like the JS helper (DST-safe by rounding). */
fun dayDiffFromToday(nextDueMs: Long, todayStartMs: Long): Long =
    Math.round((startOfDayMs(nextDueMs) - todayStartMs).toDouble() / PLAN_DAY_MS.toDouble())

fun dueLabel(bill: TrackedBill, todayStartMs: Long): String {
    val diff = dayDiffFromToday(bill.nextDueMs, todayStartMs)
    if (diff < 0L) return "Overdue ${-diff}d"
    if (diff == 0L) return "Due today"
    if (diff <= 7L) return "Due in ${diff}d"
    val due = Instant.ofEpochMilli(bill.nextDueMs).atZone(zone)
    val base = due.format(SHORT_DATE)
    val todayYear = Instant.ofEpochMilli(todayStartMs).atZone(zone).year
    return if (due.year == todayYear) base else "$base ${due.year}"
}

fun initialOf(name: String): String {
    val first = name.trim().firstOrNull() ?: return "?"
    return first.uppercaseChar().toString()
}

/** Local YYYY-MM-DD key, exactly as the challenge classifier expects spend keys. */
fun dateKeyOfLocal(ms: Long): String {
    val d = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    return "%04d-%02d-%02d".format(Locale.ROOT, d.year, d.monthValue, d.dayOfMonth)
}

private fun jsNumberOrNaN(s: String?): Double {
    if (s == null) return Double.NaN
    val trimmed = s.trim()
    if (trimmed.isEmpty()) return 0.0 // JS Number('') == 0
    return trimmed.toDoubleOrNull() ?: Double.NaN
}

private fun isSafeInteger(d: Double): Boolean =
    d.isFinite() && d % 1.0 == 0.0 && abs(d) <= 9_007_199_254_740_991.0

/** Formats a local date key; JS Date month/day overflow normalizes (2025-13-40 -> 9 Feb 2026). */
fun formatDateKey(dateKey: String, nowMs: Long): String {
    val parts = dateKey.split("-")
    val year = jsNumberOrNaN(parts.getOrNull(0))
    val month = jsNumberOrNaN(parts.getOrNull(1))
    val day = jsNumberOrNaN(parts.getOrNull(2))
    if (!isSafeInteger(year) || !isSafeInteger(month) || !isSafeInteger(day)) return dateKey
    val date = try {
        var y = year.toLong()
        if (y in 0L..99L) y += 1900L // JS Date constructor maps 0..99 to 1900..1999
        LocalDate.of(y.toInt(), 1, 1)
            .plusMonths(month.toLong() - 1L)
            .plusDays(day.toLong() - 1L)
    } catch (_: Exception) {
        return dateKey
    }
    val base = date.format(SHORT_DATE)
    val nowYear = Instant.ofEpochMilli(nowMs).atZone(zone).year
    return if (date.year == nowYear) base else "$base ${date.year}"
}

fun shortDateLabel(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone).format(SHORT_DATE)

/** Start of the next local day (DST-safe calendar step). */
fun nextMidnightMs(nowMs: Long): Long {
    val date = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
}

fun parseDateKeyToMs(dateKey: String): Long? {
    val parts = dateKey.trim().split("-")
    if (parts.size != 3) return null
    val y = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    val d = parts[2].toIntOrNull() ?: return null
    return try {
        LocalDate.of(y, m, d).atStartOfDay(zone).toInstant().toEpochMilli()
    } catch (_: Exception) {
        null
    }
}

// ---- Money text ----

fun planMoney(paise: Long, stealth: Boolean): String =
    if (stealth) "•••••" else Money.formatPaise(paise)

/** Rs text seed for an amount field: "1000" or "1000.50", empty when absent/invalid. */
fun planRupeesText(paise: Long?): String {
    if (paise == null || paise <= 0L) return ""
    val rupees = paise / 100
    val rem = (paise % 100).toInt()
    return if (rem == 0) "$rupees" else "$rupees.${rem.toString().padStart(2, '0')}"
}

/** Digits and a single decimal point only. */
fun sanitizePlanRupeeInput(raw: String): String {
    val filtered = raw.filter { it.isDigit() || it == '.' }
    val dot = filtered.indexOf('.')
    if (dot < 0) return filtered
    return filtered.substring(0, dot + 1) + filtered.substring(dot + 1).replace(".", "")
}

/** Parses a rupee text field to positive paise; null for empty/invalid/zero. */
fun parseRupeesToPaise(raw: String): Long? {
    val text = sanitizePlanRupeeInput(raw)
    if (text.isEmpty() || text == ".") return null
    return try {
        val value = BigDecimal(text)
        if (value <= BigDecimal.ZERO) return null
        value.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
    } catch (_: Exception) {
        null
    }
}

fun planRowId(prefix: String, nowMs: Long): String =
    "$prefix-$nowMs-${UUID.randomUUID().toString().take(8)}"

// ---- Transactions adapter ----

/** One live transaction as Plan's math sees it (repository rows mapped here). */
data class PlanTx(
    val id: String,
    val amountPaise: Long,
    val isIncome: Boolean,
    val category: String,
    val merchant: String = "",
    val paymentMethod: String? = null,
    val timestampMs: Long,
    val isDeleted: Boolean = false,
)

/**
 * Daily counted-spend adapter for challenge classification: expense-only,
 * no Transfer (category or payment method), not deleted, amount > 0, inside
 * [startMs, endMs] inclusive, keyed by local date.
 */
fun buildDailySpendPaise(txs: List<PlanTx>, startMs: Long, endMs: Long): Map<String, Long> {
    val totals = LinkedHashMap<String, Long>()
    for (tx in txs) {
        if (tx.isIncome || tx.isDeleted) continue
        if (tx.category == "Transfer" || tx.paymentMethod == "TRANSFER") continue
        if (tx.amountPaise <= 0L) continue
        if (tx.timestampMs < startMs || tx.timestampMs > endMs) continue
        val key = dateKeyOfLocal(tx.timestampMs)
        val prev = totals[key] ?: 0L
        totals[key] = try {
            Math.addExact(prev, tx.amountPaise)
        } catch (_: ArithmeticException) {
            Long.MAX_VALUE // classifier rejects non-safe sums exactly like the JS guard
        }
    }
    return totals
}

// ---- Bills ----

data class BillGroups(
    val todayStartMs: Long,
    val overdue: List<TrackedBill>,
    val dueSoon: List<TrackedBill>,
    val later: List<TrackedBill>,
) {
    val activeCount: Int get() = overdue.size + dueSoon.size + later.size
}

fun billGroups(bills: List<TrackedBill>, nowMs: Long): BillGroups {
    val todayStartMs = startOfDayMs(nowMs)
    val active = bills.filter { it.active }.sortedBy { it.nextDueMs }
    val overdue = mutableListOf<TrackedBill>()
    val dueSoon = mutableListOf<TrackedBill>()
    val later = mutableListOf<TrackedBill>()
    for (bill in active) {
        val diff = dayDiffFromToday(bill.nextDueMs, todayStartMs)
        when {
            diff < 0L -> overdue += bill
            diff <= 7L -> dueSoon += bill
            else -> later += bill
        }
    }
    return BillGroups(todayStartMs, overdue, dueSoon, later)
}

// ---- Sorted tabs ----

fun sortedGoals(goals: List<GoalRow>): List<GoalRow> = goals.sortedByDescending { it.createdAtMs }

fun sortedChallenges(challenges: List<ChallengeRow>): List<ChallengeRow> =
    challenges.sortedWith(
        compareByDescending<ChallengeRow> { it.startMs }.thenByDescending { it.createdAtMs },
    )

// ---- Budgets ----

data class PlanBudgetGroups(
    val limits: List<BudgetRow>,
    val expected: List<BudgetRow>,
    val target: List<BudgetRow>,
) {
    val total: Int get() = limits.size + expected.size + target.size
}

fun budgetGroups(budgets: List<BudgetRow>, categoryLimitsPaise: Map<String, Any?>): PlanBudgetGroups {
    val active = effectiveBudgets(budgets, categoryLimitsPaise).filter { it.active }
    return PlanBudgetGroups(
        limits = active.filter { it.kind == BudgetKind.LIMIT },
        expected = active.filter { it.kind == BudgetKind.EXPECTED },
        target = active.filter { it.kind == BudgetKind.TARGET },
    )
}

// ---- Row views ----

data class PlanGoalView(
    val savedPaise: Long,
    val remainingPaise: Long,
    val pctFloored: Long,
    val funded: Boolean,
    val subText: String,
    val remainingLabel: String,
    val paceText: String?,
)

fun goalView(goal: GoalRow, txById: Map<String, PlanTx>, nowMs: Long, stealth: Boolean): PlanGoalView {
    val contributions = mutableListOf<GoalContributionView>()
    for (txId in goal.linkedTxIds) {
        val tx = txById[txId] ?: continue
        if (tx.isDeleted) continue
        if (tx.category == "Transfer" || tx.paymentMethod == "TRANSFER" || tx.isIncome) continue
        contributions += GoalContributionView(txId, tx.amountPaise, tx.timestampMs)
    }
    val progress = GoalProgresses.computeGoalProgress(GoalInput(goal.targetPaise, contributions), nowMs)
    val savedPaise = progress?.savedPaise ?: 0L
    val remainingPaise = progress?.remainingPaise ?: goal.targetPaise
    val pctFloored = progress?.pctFloored ?: 0L
    val funded = progress != null && remainingPaise == 0L

    var paceText: String? = null
    val targetDateMs = goal.targetDateMs
    if (!funded && targetDateMs != null && targetDateMs > nowMs) {
        val monthsLeft = maxOf(1L, ceil((targetDateMs - nowMs).toDouble() / (30.0 * PLAN_DAY_MS)).toLong())
        val pacePaise = GoalProgresses.goalMonthlyPace(
            GoalMonthlyPaceInput(savedPaise, goal.targetPaise, monthsLeft),
        )
        if (pacePaise != null && pacePaise > 0L) {
            paceText = "${planMoney(pacePaise, stealth)}/mo by ${shortDateLabel(targetDateMs)}"
        }
    }
    val remainingLabel = when {
        funded -> "Funded"
        stealth -> "remaining amount hidden"
        else -> "${Money.formatPaise(remainingPaise)} remaining"
    }
    val subText = if (funded) "Funded" else "$pctFloored% · ${planMoney(remainingPaise, stealth)} left"
    return PlanGoalView(savedPaise, remainingPaise, pctFloored, funded, subText, remainingLabel, paceText)
}

// ---- Goal transaction linking (AddToGoalSheet) ----

/** Sanitizer cap for one goal's `linkedTxIds` (data StoreHelpers). */
const val MAX_GOAL_LINKS: Int = 500

/**
 * Counted-expense predicate from the JS picker: a transaction can only move a
 * goal's progress when it is a live, non-Transfer expense with a positive
 * amount and a timestamp that is not in the future.
 */
fun isGoalLinkCandidate(tx: PlanTx, nowMs: Long): Boolean =
    !tx.isIncome &&
        !tx.isDeleted &&
        tx.category != "Transfer" &&
        tx.paymentMethod != "TRANSFER" &&
        tx.amountPaise > 0L &&
        tx.timestampMs <= nowMs

/** Linkable transactions, newest first (stable for equal timestamps like JS sort). */
fun goalLinkCandidates(txs: List<PlanTx>, nowMs: Long): List<PlanTx> =
    txs.filter { isGoalLinkCandidate(it, nowMs) }.sortedByDescending { it.timestampMs }

/**
 * Transaction id -> name of the goal that already owns it, ignoring
 * [currentGoalId]. The first goal in stored order wins, mirroring the
 * sanitizer's claim order so the picker never promises a link the write drops.
 */
fun claimedGoalByTxId(goals: List<GoalRow>, currentGoalId: String?): Map<String, String> {
    val claimed = LinkedHashMap<String, String>()
    for (goal in goals) {
        if (goal.id == currentGoalId) continue
        for (txId in goal.linkedTxIds) {
            if (!claimed.containsKey(txId)) claimed[txId] = goal.name
        }
    }
    return claimed
}

/**
 * Initial ticks when the sheet opens: only linked ids that are still counted
 * candidates. Linked ids outside the picker (deleted, transfer, future, …) are
 * left untouched by Save so undoing a delete can make them count again.
 */
fun seedGoalLinkDraft(goal: GoalRow, candidates: List<PlanTx>): Set<String> {
    val candidateIds = candidates.mapTo(HashSet()) { it.id }
    val seed = LinkedHashSet<String>()
    for (txId in goal.linkedTxIds) if (txId in candidateIds) seed.add(txId)
    return seed
}

/** Flips one tick; a transaction claimed by another goal can never be ticked. */
fun toggleGoalLink(
    draft: Set<String>,
    txId: String,
    claimedByOtherGoal: Map<String, String>,
): Set<String> {
    if (claimedByOtherGoal.containsKey(txId)) return draft
    val next = LinkedHashSet(draft)
    if (!next.remove(txId)) next.add(txId)
    return next
}

/** One picker row: the transaction, its tick, and the other goal owning it. */
data class GoalLinkRow(
    val tx: PlanTx,
    val checked: Boolean,
    val claimedByGoalName: String?,
) {
    val enabled: Boolean get() = claimedByGoalName == null
}

/**
 * Picker rows for a search query (merchant contains, case-insensitive).
 * Claimed rows stay in the list but are disabled with their owner's name.
 */
fun goalLinkRows(
    candidates: List<PlanTx>,
    draft: Set<String>,
    claimedByOtherGoal: Map<String, String>,
    query: String = "",
): List<GoalLinkRow> {
    val q = query.trim().lowercase(Locale.ROOT)
    return candidates.asSequence()
        .filter { q.isEmpty() || it.merchant.lowercase(Locale.ROOT).contains(q) }
        .map { GoalLinkRow(it, it.id in draft, claimedByOtherGoal[it.id]) }
        .toList()
}

/** The persisted change a successful save applies. */
data class GoalLinkSave(
    val updated: GoalRow,
    val removals: List<String>,
    val additions: List<String>,
)

sealed interface GoalLinkSaveResult {
    data class Error(val message: String) : GoalLinkSaveResult
    data class Success(val save: GoalLinkSave) : GoalLinkSaveResult
}

private fun tickedTransactions(n: Int): String =
    "$n ticked transaction${if (n == 1) "" else "s"}"

/**
 * Validates a draft against the current goal before anything is written, the
 * JS handleSave contract: unticking a counted link removes it, ticking adds it,
 * invisible links are preserved, the 500 cap and inactive goals only block
 * additions, and a claimed transaction is refused instead of silently stolen.
 */
fun planGoalLinkSave(
    goal: GoalRow?,
    draft: Set<String>,
    candidates: List<PlanTx>,
    claimedByOtherGoal: Map<String, String> = emptyMap(),
): GoalLinkSaveResult {
    if (goal == null) {
        return GoalLinkSaveResult.Error("This goal no longer exists. Close and try again.")
    }
    val candidateIds = candidates.mapTo(HashSet()) { it.id }
    val liveLinked = LinkedHashSet(goal.linkedTxIds)
    val removals = liveLinked.filter { it in candidateIds && it !in draft }
    val additions = candidates.asSequence()
        .map { it.id }
        .filter { it in draft && it !in liveLinked }
        .toList()
    val blocked = additions.filter { claimedByOtherGoal.containsKey(it) }
    if (blocked.isNotEmpty()) {
        val n = blocked.size
        return GoalLinkSaveResult.Error(
            "${tickedTransactions(n)} already linked to another goal. " +
                "Untick ${if (n == 1) "it" else "them"} and try again.",
        )
    }
    val resultingCount = liveLinked.size - removals.size + additions.size
    if (additions.isNotEmpty() && resultingCount > MAX_GOAL_LINKS) {
        return GoalLinkSaveResult.Error(
            "${tickedTransactions(additions.size)} could not be linked — this goal is at its limit. " +
                "Untick some transactions and try again.",
        )
    }
    if (additions.isNotEmpty() && !goal.active) {
        return GoalLinkSaveResult.Error(
            "${tickedTransactions(additions.size)} could not be linked — this goal is inactive. " +
                "Reactivate it and try again.",
        )
    }
    val updatedLinks = liveLinked.filter { it !in removals } + additions
    return GoalLinkSaveResult.Success(
        GoalLinkSave(goal.copy(linkedTxIds = updatedLinks), removals, additions),
    )
}

/** Progress the goal would show if the draft were saved now. */
fun goalLinkPreview(
    goal: GoalRow,
    draft: Set<String>,
    txById: Map<String, PlanTx>,
    nowMs: Long,
    stealth: Boolean,
): PlanGoalView = goalView(goal.copy(linkedTxIds = draft.toList()), txById, nowMs, stealth)

data class PlanChallengeView(
    val pct: Long,
    val statusText: String,
    val failed: Boolean,
    val streakText: String?,
    val limitLabel: String,
)

fun challengeView(challenge: ChallengeRow, txs: List<PlanTx>, nowMs: Long, stealth: Boolean): PlanChallengeView {
    val dailySpendPaise = buildDailySpendPaise(txs, challenge.startMs, challenge.endMs)
    val classified = Challenges.classifyChallengeDays(
        ClassifyChallengeDaysInput(
            startMs = challenge.startMs,
            endMs = challenge.endMs,
            dailySpendPaise = dailySpendPaise,
            dailyLimitPaise = challenge.dailyLimitPaise,
            graceDaysAllowed = challenge.graceDaysAllowed,
            nowMs = nowMs,
        ),
    )
    val pct = classified?.let { Challenges.challengeProgressPct(it, it.days.size.toLong()) } ?: 0L
    val ended = challenge.endMs < nowMs
    var failed = false
    val status = when {
        classified == null -> "Status unavailable"
        classified.failed -> {
            failed = true
            val firstSpent = classified.days.firstOrNull { it.kind == ChallengeDayKind.SPENT }
            "Failed on ${firstSpent?.let { formatDateKey(it.dateKey, nowMs) } ?: "—"}"
        }
        ended -> "Finished · ${classified.cleanDays} clean days · ${classified.graceUsed} grace used"
        else -> "${classified.cleanDays} clean days · ${classified.graceUsed} grace used"
    }
    val streakText = classified?.let {
        "Longest streak ${it.longestCleanStreak} day${if (it.longestCleanStreak == 1L) "" else "s"}"
    }
    val limitLabel = if (stealth) {
        "daily limit hidden"
    } else {
        "daily limit ${Money.formatPaise(challenge.dailyLimitPaise)} per day"
    }
    return PlanChallengeView(pct, status, failed, streakText, limitLabel)
}

data class PlanBudgetView(
    val kindLabel: String,
    val subText: String,
    val pctFloored: Long,
    val barPct: Long,
    val statusText: String?,
    val amountText: String,
)

fun budgetView(budget: BudgetRow, txs: List<PlanTx>, nowMs: Long, stealth: Boolean): PlanBudgetView {
    val row = EffectiveBudgetRowLike(
        category = budget.category,
        basePaise = budget.basePaise,
        rolloverEnabled = budget.rolloverEnabled,
        cycleStartDay = budget.cycleStartDay.toInt(),
        createdAtMs = budget.createdAtMs,
    )
    val txLikes = txs.map {
        EffectiveBudgetTxLike(
            amountPaise = it.amountPaise,
            isIncome = it.isIncome,
            category = it.category,
            paymentMethod = it.paymentMethod,
            isDeleted = it.isDeleted,
            timestampMs = it.timestampMs,
        )
    }
    val eff = BudgetRollover.computeEffectiveBudget(row, txLikes, nowMs)
    val spentPaise = eff?.spentPaise ?: 0L
    val carryPaise = eff?.carryPaise ?: 0L
    val effectivePaise = eff?.effectiveLimitPaise ?: budget.basePaise
    val usage = eff?.let {
        BudgetWindows.budgetUsage(it.spentPaise, it.effectiveLimitPaise, it.elapsedMs, it.windowMs)
    }
    val pctFloored = usage?.pctFloored ?: 0L
    val barPct = minOf(100L, pctFloored)
    val isLimit = budget.kind == BudgetKind.LIMIT
    val statusText = when {
        isLimit && usage?.isOver == true -> "Over limit"
        isLimit && usage?.warn == true -> "Near limit"
        else -> null
    }
    val carryNote = when {
        carryPaise > 0L -> " · +${planMoney(carryPaise, stealth)} carried"
        carryPaise < 0L -> " · ${planMoney(carryPaise, stealth)} carried"
        else -> ""
    }
    val kindLabel = when (budget.kind) {
        BudgetKind.LIMIT -> "Limit"
        BudgetKind.EXPECTED -> "Expected"
        BudgetKind.TARGET -> "Target"
    }
    val subText = if (isLimit) {
        "${planMoney(spentPaise, stealth)} of ${planMoney(effectivePaise, stealth)}$carryNote"
    } else {
        "$pctFloored% of ${planMoney(effectivePaise, stealth)}$carryNote"
    }
    return PlanBudgetView(kindLabel, subText, pctFloored, barPct, statusText, planMoney(effectivePaise, stealth))
}

// ---- Mark paid / skip (JS store semantics) ----

/**
 * One clamped cadence step from an anchor; the fallback when the schedule cap
 * is hit. Weekly is fixed 7*24h like JS; month/year steps keep local wall time
 * and clamp the day to the target month's length.
 */
fun advanceOneCadenceStep(anchorMs: Long, cadence: BillCadence): Long? {
    if (cadence == BillCadence.WEEKLY) {
        return try {
            Math.addExact(anchorMs, 7L * PLAN_DAY_MS)
        } catch (_: ArithmeticException) {
            null
        }
    }
    return try {
        val anchor = Instant.ofEpochMilli(anchorMs).atZone(zone)
        val next = if (cadence == BillCadence.YEARLY) anchor.plusYears(1) else anchor.plusMonths(1)
        next.toInstant().toEpochMilli()
    } catch (_: Exception) {
        null
    }
}

/**
 * Port of the JS `markBillPaid`: rejects non-positive payment times, inactive
 * or ended bills; increments payments, advances strictly past both the due
 * date and the payment time, and deactivates on the final installment.
 */
fun markBillPaidUpdate(bill: TrackedBill, paidMs: Long): TrackedBill? {
    if (paidMs <= 0L) return null
    if (!bill.active || BillSchedule.isBillEnded(bill)) return null
    val paymentsMade = bill.paymentsMade + 1
    val total = bill.totalPayments
    val ended = total != null && paymentsMade >= total
    val base = maxOf(paidMs, bill.nextDueMs)
    val nextDueMs = BillSchedule.nextDueAfter(bill, base + 1)
        ?: advanceOneCadenceStep(base, bill.cadence)
        ?: return null
    return bill.copy(
        paymentsMade = paymentsMade,
        lastPaidMs = paidMs,
        nextDueMs = nextDueMs,
        active = if (ended) false else bill.active,
    )
}

/** Port of the JS `skipBillOccurrence`: same guards, no payment bookkeeping. */
fun skipBillOccurrenceUpdate(bill: TrackedBill): TrackedBill? {
    if (!bill.active || BillSchedule.isBillEnded(bill)) return null
    val nextDueMs = BillSchedule.nextDueAfter(bill, bill.nextDueMs + 1)
        ?: advanceOneCadenceStep(bill.nextDueMs, bill.cadence)
        ?: return null
    return bill.copy(nextDueMs = nextDueMs)
}

// ---- Mark-paid date options ----

enum class PaidDateKind(val label: String) {
    TODAY("Today"),
    YESTERDAY("Yesterday"),
    DUE("Due date"),
}

data class PaidDateOption(val kind: PaidDateKind, val ms: Long)

/**
 * Port of `markPaidSummary` date options: today, yesterday and (when already
 * reached) the due date, deduped with today/yesterday winning, never future,
 * newest first.
 */
fun paidDateOptions(bill: TrackedBill, nowMs: Long): List<PaidDateOption> {
    val todayStartMs = startOfDayMs(nowMs)
    val todayDate = Instant.ofEpochMilli(todayStartMs).atZone(zone).toLocalDate()
    val yesterdayStartMs = todayDate.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val dueStartMs = if (bill.nextDueMs > 0L) startOfDayMs(bill.nextDueMs) else todayStartMs
    val byMs = LinkedHashMap<Long, PaidDateKind>()

    fun offer(ms: Long, kind: PaidDateKind) {
        if (ms > nowMs || byMs.containsKey(ms)) return
        byMs[ms] = kind
    }
    offer(todayStartMs, PaidDateKind.TODAY)
    offer(yesterdayStartMs, PaidDateKind.YESTERDAY)
    if (bill.nextDueMs > 0L && bill.nextDueMs <= nowMs) offer(dueStartMs, PaidDateKind.DUE)
    return byMs.entries.map { PaidDateOption(it.value, it.key) }.sortedByDescending { it.ms }
}

// ---- Bill editor form ----

/** Caps mirrored from the JS sheet and the tracked-bill sanitizer. */
const val BILL_MERCHANT_MAX_LENGTH: Int = 60
const val BILL_NOTE_MAX_LENGTH: Int = 200
const val BILL_FUNDING_ACCOUNT_MAX_LENGTH: Int = 120
const val BILL_TOTAL_PAYMENTS_MAX_DIGITS: Int = 6

private const val BILL_MAX_SAFE_PAYMENTS: Long = 9_007_199_254_740_991L

/** JS Date range bound; mirrors the guard used by the ported date logic. */
private const val MAX_DATE_MS_PLAN: Long = 8_640_000_000_000_000L

/**
 * Editable text state of the bill sheet. Only fields the JS sheet (or the
 * documented funding-key field) can change live here; id, anchor, payments
 * made, last paid and active stay on the row and are preserved on save.
 */
data class BillFormState(
    val merchant: String = "",
    val amountText: String = "",
    val cadence: BillCadence = BillCadence.MONTHLY,
    val dueText: String = "",
    val totalPaymentsText: String = "",
    val note: String = "",
    val fundingAccountKeyText: String = "",
)

/** Seeds the sheet for a bill (edit) or a blank one (new), like the JS reset block. */
fun seedBillForm(bill: TrackedBill?, nowMs: Long): BillFormState = BillFormState(
    merchant = bill?.merchant ?: "",
    amountText = planRupeesText(bill?.amountPaise),
    cadence = bill?.cadence ?: BillCadence.MONTHLY,
    dueText = formatBillDueText(
        bill?.nextDueMs ?: firstBillDueMs(BillCadence.MONTHLY, nowMs),
    ),
    totalPaymentsText = bill?.totalPayments?.toString() ?: "",
    note = bill?.note ?: "",
    fundingAccountKeyText = bill?.fundingAccountKey ?: "",
)

/** Local DD-MM-YYYY for a timestamp, exactly like the JS `formatDueDate`. */
fun formatBillDueText(ms: Long): String {
    if (ms.coerceIn(-MAX_DATE_MS_PLAN, MAX_DATE_MS_PLAN) != ms) return ""
    val d = try {
        Instant.ofEpochMilli(ms).atZone(zone)
    } catch (_: RuntimeException) {
        return ""
    }
    return "%02d-%02d-%04d".format(Locale.ROOT, d.dayOfMonth, d.monthValue, d.year)
}

/**
 * First due date for a new bill: one clamped cadence step from creation
 * (JS `firstDueMs`), delegated to the ported [BillSchedule] occurrence math.
 */
fun firstBillDueMs(cadence: BillCadence, fromMs: Long): Long {
    val seed = TrackedBill(
        id = "seed",
        merchant = "seed",
        amountPaise = 1L,
        cadence = cadence,
        nextDueMs = fromMs,
        anchorMs = fromMs,
        lastPaidMs = null,
        paymentsMade = 0L,
        totalPayments = null,
        fundingAccountKey = null,
        active = true,
        note = null,
    )
    return BillSchedule.nextDueAfter(seed, fromMs + 1) ?: fromMs
}

/**
 * Parses the DD-MM-YYYY due field keeping the seed's time of day, exactly like
 * the JS `parseDueDate`: impossible dates (31-02) are rejected, not clamped.
 */
fun parseBillDueText(text: String, seedMs: Long): Long? {
    val m = Regex("^(\\d{1,2})-(\\d{1,2})-(\\d{4})$").find(text.trim()) ?: return null
    val day = m.groupValues[1].toIntOrNull() ?: return null
    val month = m.groupValues[2].toIntOrNull() ?: return null
    val year = m.groupValues[3].toIntOrNull() ?: return null
    val date = try {
        LocalDate.of(year, month, day)
    } catch (_: RuntimeException) {
        return null
    }
    val time = try {
        Instant.ofEpochMilli(seedMs).atZone(zone).toLocalTime()
    } catch (_: RuntimeException) {
        return null
    }
    return date.atTime(time).atZone(zone).toInstant().toEpochMilli()
}

/** Parsed optional total payments: [value] null when blank, [valid] false when malformed. */
data class BillTotalPaymentsField(val value: Long?, val valid: Boolean)

/**
 * JS validation: blank is valid (open-ended); otherwise digits only, a safe
 * integer and greater than zero.
 */
fun parseBillTotalPayments(raw: String): BillTotalPaymentsField {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return BillTotalPaymentsField(null, true)
    if (trimmed.any { it !in '0'..'9' }) return BillTotalPaymentsField(null, false)
    val value = trimmed.toLongOrNull() ?: return BillTotalPaymentsField(null, false)
    if (value <= 0L || value > BILL_MAX_SAFE_PAYMENTS) return BillTotalPaymentsField(null, false)
    return BillTotalPaymentsField(value, true)
}

/** Trimmed note capped like the sanitizer; blank clears to null. */
fun sanitizeBillNote(raw: String): String? {
    val trimmed = raw.trim()
    return if (trimmed.isEmpty()) null else trimmed.take(BILL_NOTE_MAX_LENGTH)
}

/**
 * Trimmed funding account key capped like the sanitizer; blank clears to null.
 * The sheet picks from the persisted account store, so this cap is only a
 * final guard against a legacy key longer than the field ever allowed.
 */
fun sanitizeBillFundingKey(raw: String): String? {
    val trimmed = raw.trim()
    return if (trimmed.isEmpty()) null else trimmed.take(BILL_FUNDING_ACCOUNT_MAX_LENGTH)
}

/**
 * Funding account pills for the bill sheet: the persisted account keys in
 * store order, deduped, plus the bill's current key when the account store no
 * longer knows it. Editing must never silently clear an existing funding
 * account, and a blank current value is the "None" option (adds nothing).
 */
fun billFundingOptions(accountKeys: List<String>, current: String?): List<String> {
    val options = LinkedHashSet<String>()
    for (key in accountKeys) {
        val trimmed = key.trim()
        if (trimmed.isNotEmpty()) options.add(trimmed)
    }
    val currentKey = current?.trim().orEmpty()
    if (currentKey.isNotEmpty()) options.add(currentKey)
    return options.toList()
}

/**
 * Friendly label for a funding-account pill: prettified bank plus the last
 * four digits ("HDFC ····1234" style), parsed from the canonical key. Optional
 * [bankName]/[accountMask] win when a caller already has stored row fields.
 * Falls back to the raw key when nothing can be resolved; a blank key is "".
 */
fun billFundingLabel(key: String, bankName: String? = null, accountMask: String? = null): String {
    val raw = key.trim()
    if (raw.isEmpty()) return ""
    val parsed = AccountKey.parseAccountKey(raw)
    val bank = AccountKey.normalizeBankName(bankName).ifEmpty { parsed?.bank.orEmpty() }
    val mask = AccountKey.normalizeMask(accountMask).ifEmpty { parsed?.mask.orEmpty() }
    val label = buildString {
        if (bank.isNotEmpty()) append(prettifyBankName(bank))
        if (mask.isNotEmpty()) {
            if (isNotEmpty()) append(' ')
            append("····").append(mask)
        }
    }
    return label.ifEmpty { raw }
}

/** Blocking error for the funding key field (the sanitizer would silently truncate). */
fun billFundingKeyError(raw: String): String? =
    if (raw.trim().length > BILL_FUNDING_ACCOUNT_MAX_LENGTH) {
        "Keep the account key under $BILL_FUNDING_ACCOUNT_MAX_LENGTH characters"
    } else {
        null
    }

/** Read-only last-paid display; never editable (the store owns it via mark paid). */
fun billLastPaidLabel(lastPaidMs: Long?): String =
    lastPaidMs?.let { shortDateLabel(it) } ?: "Never"

/**
 * Validates the form and applies it to [base], preserving every field the sheet
 * cannot edit (id, last paid, payments made, active, and the anchor unless the
 * due date or cadence changed). A null [base] creates a bill with the JS
 * `addTrackedBill` defaults. Returns null when any field is invalid.
 */
fun applyBillForm(base: TrackedBill?, form: BillFormState, nowMs: Long): TrackedBill? {
    val merchant = form.merchant.trim()
    if (merchant.isEmpty() || merchant.length > BILL_MERCHANT_MAX_LENGTH) return null
    val amount = parseRupeesToPaise(form.amountText) ?: return null
    val due = parseBillDueText(form.dueText, base?.nextDueMs ?: nowMs) ?: return null
    val total = parseBillTotalPayments(form.totalPaymentsText)
    if (!total.valid) return null
    if (billFundingKeyError(form.fundingAccountKeyText) != null) return null
    val note = sanitizeBillNote(form.note)
    val funding = sanitizeBillFundingKey(form.fundingAccountKeyText)
    if (base == null) {
        return TrackedBill(
            id = planRowId("bill", nowMs),
            merchant = merchant,
            amountPaise = amount,
            cadence = form.cadence,
            nextDueMs = due,
            anchorMs = due,
            lastPaidMs = null,
            paymentsMade = 0,
            totalPayments = total.value,
            fundingAccountKey = funding,
            active = true,
            note = note,
        )
    }
    return base.copy(
        merchant = merchant,
        amountPaise = amount,
        cadence = form.cadence,
        nextDueMs = due,
        anchorMs = BillSchedule.reconciledAnchorMs(base, due, form.cadence),
        totalPayments = total.value,
        fundingAccountKey = funding,
        note = note,
    )
}
