package io.kharcha.nativeapp.ui

import io.kharcha.data.BudgetKind
import io.kharcha.data.BudgetRow
import io.kharcha.data.ConsciencePrefs
import io.kharcha.data.effectiveBudgets
import io.kharcha.data.insightDismissalKey
import io.kharcha.data.isInsightDismissed
import io.kharcha.logic.AccountIdentityInput
import io.kharcha.logic.AccountKey
import io.kharcha.logic.BudgetRollover
import io.kharcha.logic.BudgetTrafficStatus
import io.kharcha.logic.BudgetUsage
import io.kharcha.logic.BudgetWindows
import io.kharcha.logic.CategoryBudgets
import io.kharcha.logic.Conscience
import io.kharcha.logic.ConscienceTxLike
import io.kharcha.logic.Consistency
import io.kharcha.logic.ConsistencyTx
import io.kharcha.logic.EffectiveBudgetRowLike
import io.kharcha.logic.EffectiveBudgetTxLike
import io.kharcha.logic.Forecast
import io.kharcha.logic.ForecastTxLike
import io.kharcha.logic.InsightFacts
import io.kharcha.logic.InsightTxLike
import io.kharcha.logic.MerchantOutlierOptions
import io.kharcha.logic.Money
import io.kharcha.logic.SavingsBand
import io.kharcha.logic.SavingsRates
import io.kharcha.logic.SpendingBurstOptions
import io.kharcha.logic.TrackedBill
import io.kharcha.logic.TrackedBillLike
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.atan2

/**
 * Pure helpers for the second Insights parity slice, ported from
 * `app/(tabs)/insights.tsx` and `src/components/{InsightsMonthOutlook,
 * InsightsConsistencyCard, InsightsWorthNoting, InsightsCategoryBudgets}.tsx`.
 * No Compose imports, so every rule is JVM-unit-testable.
 *
 * Every detector, forecast, savings band, budget-window and traffic-light
 * reading comes from the already-ported logic objects ([Forecast],
 * [Consistency], [InsightFacts], [Conscience], [CategoryBudgets],
 * [BudgetRollover], [BudgetWindows]); this file only composes their output
 * into card row models and applies the JS dismissal/formatting rules.
 */

private const val DAY_MS = 86_400_000L
private const val MAX_JS_DATE_MS = 8_640_000_000_000_000L
private const val BURST_MIN_COUNT = 4L
private const val BURST_WINDOW_MS = 3_600_000L

private val SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/**
 * One transaction as the cards need it: the analytics fields plus the
 * account/balance snapshots the month outlook uses for runway.
 */
data class InsightsCardTx(
    val id: Long,
    val merchant: String,
    val category: String,
    val amountPaise: Long,
    val isIncome: Boolean,
    val paymentMethod: String?,
    val isDeleted: Boolean,
    val timestampMs: Long,
    val bankName: String? = null,
    val accountMask: String? = null,
    val balancePaise: Long? = null,
)

private fun InsightsCardTx.forecastLike() = ForecastTxLike(
    amountPaise = amountPaise,
    isIncome = isIncome,
    category = category,
    timestampMs = timestampMs,
    isDeleted = isDeleted,
    paymentMethod = paymentMethod,
)

private fun InsightsCardTx.insightLike() = InsightTxLike(
    id = id.toString(),
    merchant = merchant,
    amountPaise = amountPaise,
    isIncome = isIncome,
    category = category,
    timestampMs = timestampMs,
    isDeleted = isDeleted,
    paymentMethod = paymentMethod,
)

private fun InsightsCardTx.conscienceLike() = ConscienceTxLike(
    amountPaise = amountPaise,
    isIncome = isIncome,
    category = category,
    paymentMethod = paymentMethod,
    merchant = merchant,
    isDeleted = isDeleted,
    timestampMs = timestampMs,
)

private fun InsightsCardTx.budgetLike() = EffectiveBudgetTxLike(
    amountPaise = amountPaise,
    isIncome = isIncome,
    category = category,
    paymentMethod = paymentMethod,
    isDeleted = isDeleted,
    timestampMs = timestampMs,
)

// ---- Month outlook ----

/** One titled figure inside the month-outlook card (value already formatted/masked). */
data class OutlookRow(
    val title: String,
    val value: String,
    val detail: String? = null,
)

data class MonthOutlookCard(
    val title: String,
    val caption: String = "Calendar month",
    val projection: OutlookRow? = null,
    val savings: OutlookRow? = null,
    val runway: OutlookRow? = null,
) {
    /** JS renders nothing unless at least one figure exists. */
    val visible: Boolean get() = projection != null || savings != null || runway != null
}

private fun oneDecimal(value: Double): String = String.format(Locale.ENGLISH, "%.1f", value)

/**
 * Port of the JS `monthOutlook` memo plus the `InsightsMonthOutlook` render
 * branches. Runway uses the JS latest-balance snapshot per canonical account
 * key (not derived balances); the sum is clamped at zero.
 */
fun buildMonthOutlook(
    txs: List<InsightsCardTx>,
    nowMs: Long,
    monthLabel: String,
    stealth: Boolean,
    zoneId: ZoneId = ZoneId.systemDefault(),
): MonthOutlookCard {
    val forecast = Forecast.computeMonthForecast(txs.map { it.forecastLike() }, nowMs)
    val monthStartMs = monthToDateInsightsWindow(nowMs, zoneId).startMs

    var monthIncomePaise = 0L
    val latestByAccount = LinkedHashMap<String, Pair<Long, Long>>() // balance to timestamp
    for (tx in txs) {
        if (tx.isIncome &&
            !tx.isDeleted &&
            tx.category != "Transfer" &&
            tx.paymentMethod != "TRANSFER" &&
            tx.timestampMs >= monthStartMs &&
            tx.timestampMs <= nowMs
        ) {
            monthIncomePaise += tx.amountPaise
        }
        val balance = tx.balancePaise
        if (!tx.isDeleted && tx.timestampMs <= nowMs && balance != null) {
            val key = AccountKey.accountKeyFor(AccountIdentityInput(tx.bankName, tx.accountMask))
            if (key != null) {
                val previous = latestByAccount[key]
                if (previous == null || tx.timestampMs >= previous.second) {
                    latestByAccount[key] = balance to tx.timestampMs
                }
            }
        }
    }
    val liquidPaise = maxOf(0L, latestByAccount.values.sumOf { it.first })
    val savings = SavingsRates.computeSavingsRate(monthIncomePaise, forecast.spentPaise, forecast.elapsedDays.toLong())
    val usual = forecast.usualPaise
    val runwayMonths = if (usual != null && usual > 0L && liquidPaise > 0L) {
        kotlin.math.floor((liquidPaise.toDouble() / usual.toDouble()) * 10.0) / 10.0
    } else {
        null
    }

    val money = { paise: Long -> formatInsightsMoney(paise, stealth) }

    val overUsual = forecast.overUsualPaise
    val dailyToStay = forecast.dailyToStayAtUsualPaise
    val projection = forecast.projectedPaise?.let { projected ->
        val detail = when {
            usual == null -> "at this month's pace"
            overUsual != null -> buildString {
                append(money(overUsual))
                append(" over your usual")
                if (dailyToStay != null) {
                    append(" · ")
                    append(money(dailyToStay))
                    append("/day lands on usual")
                }
            }
            else -> "Usual ${money(usual)}"
        }
        OutlookRow(title = "Projection", value = money(projected), detail = detail)
    }

    val savingsRow = savings.ratePct?.let { rate ->
        OutlookRow(
            title = "Savings",
            value = if (rate < 0L) "$rate% · over income" else "$rate% saved",
            detail = when (savings.band) {
                SavingsBand.GOOD -> "Above 20% — nice"
                SavingsBand.NEGATIVE -> "Spent more than income this month"
                null -> null
            },
        )
    }

    val runway = if (runwayMonths != null && usual != null) {
        OutlookRow(
            title = "Runway",
            value = "${oneDecimal(runwayMonths)} months",
            detail = "at your usual ${money(usual)}/mo" +
                if (runwayMonths >= 6.0) " · 6+ months covered" else "",
        )
    } else {
        null
    }

    return MonthOutlookCard(
        title = "Month outlook · $monthLabel",
        projection = projection,
        savings = savingsRow,
        runway = runway,
    )
}

// ---- Consistency ----

data class ConsistencyCard(
    val scorePct: Long,
    val label: String,
    val activeDays: Long,
    val windowDays: Long,
) {
    val fraction: Float get() = (scorePct / 100.0).toFloat().coerceIn(0f, 1f)
    val daySummary: String get() = "$activeDays of $windowDays days logged"
}

fun buildConsistencyCard(
    txs: List<InsightsCardTx>,
    nowMs: Long,
    windowDays: Double = 14.0,
): ConsistencyCard {
    val result = Consistency.computeConsistencyScore(
        transactions = txs.map { ConsistencyTx(it.timestampMs) },
        windowDays = windowDays,
        nowMs = nowMs,
    )
    return ConsistencyCard(
        scorePct = result.scorePct,
        label = result.label,
        activeDays = result.activeDays,
        windowDays = result.windowDays,
    )
}

// ---- Worth noting ----

data class WorthNotingRow(val reactKey: String, val label: String, val dismissKey: String)

data class WorthNotingInputs(
    val consciencePrefs: ConsciencePrefs = ConsciencePrefs(),
    val trackedBills: List<TrackedBill> = emptyList(),
    val recurringMerchants: Set<String> = emptySet(),
    val dismissals: Map<String, Long> = emptyMap(),
    val stealth: Boolean = false,
)

private fun shortDate(ms: Long, zoneId: ZoneId): String =
    SHORT_DATE.format(Instant.ofEpochMilli(ms).atZone(zoneId))

private fun localDateKey(ms: Long, zoneId: ZoneId): String {
    if (ms < -MAX_JS_DATE_MS || ms > MAX_JS_DATE_MS) return "NaN-NaN-NaN"
    return try {
        val date = Instant.ofEpochMilli(ms).atZone(zoneId).toLocalDate()
        "%04d-%02d-%02d".format(Locale.ENGLISH, date.year, date.monthValue, date.dayOfMonth)
    } catch (_: RuntimeException) {
        "NaN-NaN-NaN"
    }
}

private fun mondayStartMs(ms: Long, zoneId: ZoneId): Long? = try {
    val date = Instant.ofEpochMilli(ms).atZone(zoneId).toLocalDate()
    val monday = date.minusDays((date.dayOfWeek.value - 1).toLong())
    monday.atStartOfDay(zoneId).toInstant().toEpochMilli()
} catch (_: RuntimeException) {
    null
}

private fun countedForDays(tx: ConscienceTxLike, nowMs: Long): Boolean =
    !tx.isIncome &&
        !tx.isDeleted &&
        tx.category != "Transfer" &&
        tx.paymentMethod != "TRANSFER" &&
        tx.timestampMs <= nowMs &&
        tx.amountPaise > 0L

/**
 * Port of the JS `insightFactRows` memo: detectors in severity order
 * (bills-due > burst > late-night > weekly-spike > spike > large-tx >
 * merchant-outlier), each row filtered through the severity-bucketed
 * dismissal record. Card-use facts are omitted because this route has no
 * credit-limit source (see the slice Gaps).
 */
fun buildWorthNotingRows(
    txs: List<InsightsCardTx>,
    nowMs: Long,
    inputs: WorthNotingInputs,
    zoneId: ZoneId = ZoneId.systemDefault(),
): List<WorthNotingRow> {
    val insightTxs = txs.map { it.insightLike() }
    val conscienceTxs = txs.map { it.conscienceLike() }
    val prefs = inputs.consciencePrefs
    val amount = { paise: Long -> formatInsightsMoney(paise, inputs.stealth) }

    // Re-run the burst detector without a dismissed window so a later burst
    // can surface instead of the caller swallowing the first (dismissed) one.
    var eligible = conscienceTxs
    var burst = if (prefs.burst) {
        Conscience.detectSpendingBurst(eligible, nowMs, SpendingBurstOptions(BURST_MIN_COUNT, BURST_WINDOW_MS))
    } else {
        null
    }
    while (burst != null &&
        isInsightDismissed(inputs.dismissals, insightDismissalKey("burst", burst.windowStartMs.toString(), 0.0))
    ) {
        val dismissedStart = burst.windowStartMs
        val dismissedEnd = dismissedStart + BURST_WINDOW_MS
        eligible = eligible.filterNot { it.timestampMs in dismissedStart..dismissedEnd }
        val next = Conscience.detectSpendingBurst(eligible, nowMs, SpendingBurstOptions(BURST_MIN_COUNT, BURST_WINDOW_MS))
        if (next == null || next.windowStartMs == dismissedStart) break
        burst = next
    }
    val lateNight = if (prefs.lateNight) Conscience.detectLateNightSpend(conscienceTxs, nowMs) else null
    val weeklySpike = if (prefs.weeklySpike) Conscience.detectWeeklySpike(conscienceTxs, nowMs) else null

    val rows = mutableListOf<WorthNotingRow>()
    fun pushRow(dismissKey: String, label: String, reactKey: String) {
        if (!isInsightDismissed(inputs.dismissals, dismissKey)) {
            rows += WorthNotingRow(reactKey = reactKey, label = label, dismissKey = dismissKey)
        }
    }

    for (fact in InsightFacts.detectBillsDueFacts(inputs.trackedBills.map { it.billLike() }, nowMs)) {
        pushRow(
            dismissKey = insightDismissalKey("bills-due", "${fact.billId}:${fact.dueMs}", 0.0),
            label = "${fact.merchant} bill ${amount(fact.amountPaise)} due ${shortDate(fact.dueMs, zoneId)}",
            reactKey = "bill-${fact.billId}-${fact.dueMs}",
        )
    }

    if (burst != null) {
        pushRow(
            dismissKey = insightDismissalKey("burst", burst.windowStartMs.toString(), 0.0),
            label = "Several purchases in a short burst · ${burst.count} purchases · ${amount(burst.totalPaise)}",
            reactKey = "burst-${burst.windowStartMs}",
        )
    }

    if (lateNight != null) {
        val dayKey = localDateKey(lateNight.latestMs, zoneId)
        pushRow(
            dismissKey = insightDismissalKey("late-night", dayKey, 0.0),
            label = "Late-night spending · ${lateNight.count} purchases · ${amount(lateNight.totalPaise)}",
            reactKey = "late-night-$dayKey",
        )
    }

    if (weeklySpike != null) {
        val currentWeekStart = mondayStartMs(nowMs, zoneId)
        val priorWeekDays = HashSet<String>()
        if (currentWeekStart != null) {
            for (tx in conscienceTxs) {
                if (!countedForDays(tx, nowMs)) continue
                if (tx.timestampMs >= currentWeekStart - 28 * DAY_MS && tx.timestampMs < currentWeekStart) {
                    priorWeekDays += localDateKey(tx.timestampMs, zoneId)
                }
            }
        }
        val smallSample = priorWeekDays.size < 7 || weeklySpike.usualWeekPaise <= 0L
        val label = when {
            smallSample -> "Spending this week is higher than usual · based on ${priorWeekDays.size} days · ${amount(weeklySpike.excessPaise)} more"
            inputs.stealth -> "Spending this week is higher than usual · ${amount(weeklySpike.excessPaise)} more"
            else -> "Spending this week is ${weeklySpike.pctOver}% higher than usual · ${amount(weeklySpike.excessPaise)} more"
        }
        pushRow(
            dismissKey = insightDismissalKey(
                "weekly-spike",
                (currentWeekStart ?: nowMs).toString(),
                kotlin.math.floor(weeklySpike.pctOver / 25.0),
            ),
            label = label,
            reactKey = "weekly-spike-${currentWeekStart ?: nowMs}",
        )
    }

    val spikeMonthKey = localDateKey(nowMs, zoneId).take(7)
    val nowDate = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
    val currentMonthStart = nowDate.withDayOfMonth(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
    val priorMonthStart = nowDate.withDayOfMonth(1).minusMonths(3).atStartOfDay(zoneId).toInstant().toEpochMilli()
    for (fact in InsightFacts.detectCategorySpikes(insightTxs, nowMs)) {
        val priorCatDays = HashSet<String>()
        for (tx in insightTxs) {
            if (tx.isIncome || tx.isDeleted || tx.category != fact.category || tx.category == "Transfer") continue
            if (tx.paymentMethod == "TRANSFER" || tx.amountPaise <= 0L || tx.timestampMs > nowMs) continue
            if (tx.timestampMs >= priorMonthStart && tx.timestampMs < currentMonthStart) {
                priorCatDays += localDateKey(tx.timestampMs, zoneId)
            }
        }
        val smallSample = priorCatDays.size < 7 || fact.usualPaise <= 0L
        val label = when {
            smallSample -> "${fact.category} spending is higher than usual · based on ${priorCatDays.size} days · ${amount(fact.excessPaise)} more"
            inputs.stealth -> "${fact.category} spending is higher than usual · ${amount(fact.excessPaise)} more"
            else -> "${fact.category} spending is ${fact.pctOver}% higher than usual · ${amount(fact.excessPaise)} more"
        }
        pushRow(
            dismissKey = insightDismissalKey(
                "spike",
                "$spikeMonthKey:${fact.category}",
                kotlin.math.floor(fact.pctOver / 25.0),
            ),
            label = label,
            reactKey = "spike-$spikeMonthKey-${fact.category}",
        )
    }

    InsightFacts.detectLargeTransactions(insightTxs, nowMs).take(3).forEachIndexed { index, fact ->
        val merchant = fact.merchant.trim()
        val label = if (merchant.isNotEmpty()) {
            "Unusually large ${amount(fact.amountPaise)} at $merchant"
        } else {
            "Unusually large ${amount(fact.amountPaise)}"
        }
        val largeId = fact.txId ?: if (merchant.isNotEmpty()) "$merchant-${fact.amountPaise}" else fact.category
        pushRow(
            dismissKey = insightDismissalKey("large-tx", largeId, fact.multiple.toDouble()),
            label = label,
            reactKey = "large-${fact.txId ?: "$merchant-${fact.amountPaise}-$index"}",
        )
    }

    InsightFacts.detectMerchantOutliers(
        insightTxs,
        nowMs,
        MerchantOutlierOptions(excludeMerchants = inputs.recurringMerchants),
    ).take(2).forEachIndexed { index, fact ->
        val label = if (inputs.stealth) {
            "${fact.merchant} charge is much higher than usual"
        } else {
            "${amount(fact.amountPaise)} at ${fact.merchant} is much higher than usual · usually ${amount(fact.medianPaise)}"
        }
        pushRow(
            dismissKey = insightDismissalKey(
                "merchant-outlier",
                fact.txId ?: "${fact.merchant}-${fact.amountPaise}",
                fact.multiple.toDouble(),
            ),
            label = label,
            reactKey = "merchant-outlier-${fact.txId ?: "${fact.merchant}-${fact.amountPaise}-$index"}",
        )
    }

    return rows
}

private fun TrackedBill.billLike() = TrackedBillLike(
    id = id,
    merchant = merchant,
    amountPaise = amountPaise,
    cadence = cadence,
    nextDueMs = nextDueMs,
    lastPaidMs = lastPaidMs,
    paymentsMade = paymentsMade,
    totalPayments = totalPayments,
    active = active,
)

// ---- Category budgets ----

data class CategoryBudgetCardRow(
    val category: String,
    val spendPaise: Long,
    val limitPaise: Long,
    val pct: Long,
    val barPct: Long,
    val status: BudgetTrafficStatus,
    val daysOverPace: Long,
)

data class CategoryBudgetsCard(
    val rows: List<CategoryBudgetCardRow>,
    val unbudgetedCategories: List<String>,
)

/**
 * Port of the JS `categoryBudgets` memo: active LIMIT rows from
 * [effectiveBudgets], effective spent/limit per row, the traffic reading
 * (Plan's [BudgetWindows] thresholds when a window exists, the 70/90
 * fallback otherwise), pace days and the pct-desc ordering.
 */
fun buildCategoryBudgetsCard(
    budgets: List<BudgetRow>,
    categoryLimitsPaise: Map<String, Long>,
    txs: List<InsightsCardTx>,
    nowMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): CategoryBudgetsCard {
    val limitRows = effectiveBudgets(budgets, categoryLimitsPaise)
        .filter { it.active && it.kind == BudgetKind.LIMIT }

    val monthStartMs = monthToDateInsightsWindow(nowMs, zoneId).startMs
    val monthlySpendByCategory = LinkedHashMap<String, Long>()
    for (tx in txs) {
        if (tx.isDeleted || tx.isIncome || tx.category == "Transfer" || tx.timestampMs < monthStartMs) continue
        monthlySpendByCategory[tx.category] = (monthlySpendByCategory[tx.category] ?: 0L) + tx.amountPaise
    }

    val budgetTxs = txs.map { it.budgetLike() }
    val nowDate = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
    val daysInMonth = nowDate.lengthOfMonth()

    val rows = limitRows.map { budget ->
        val eff = BudgetRollover.computeEffectiveBudget(
            row = EffectiveBudgetRowLike(
                category = budget.category,
                basePaise = budget.basePaise,
                rolloverEnabled = budget.rolloverEnabled,
                cycleStartDay = budget.cycleStartDay.toInt(),
                createdAtMs = budget.createdAtMs,
            ),
            txs = budgetTxs,
            nowMs = nowMs,
        )
        val spentPaise = eff?.spentPaise ?: (monthlySpendByCategory[budget.category] ?: 0L)
        val limitPaise = eff?.effectiveLimitPaise ?: budget.basePaise
        val status = CategoryBudgets.computeCategoryBudgetStatus(spentPaise, limitPaise)
        val usage: BudgetUsage? = if (eff != null) {
            BudgetWindows.budgetUsage(spentPaise, limitPaise, eff.elapsedMs, eff.windowMs)
        } else {
            null
        }
        val daysOverPace = if (limitPaise > 0L) {
            if (eff != null) {
                ((spentPaise.toDouble() / limitPaise.toDouble()) * (eff.windowMs.toDouble() / DAY_MS) -
                    eff.elapsedMs.toDouble() / DAY_MS).toLong()
            } else {
                ((spentPaise.toDouble() * daysInMonth.toDouble()) / limitPaise.toDouble() -
                    nowDate.dayOfMonth.toDouble()).toLong()
            }
        } else {
            0L
        }
        CategoryBudgetCardRow(
            category = budget.category,
            spendPaise = spentPaise,
            limitPaise = limitPaise,
            pct = usage?.let { maxOf(status.pct, it.pctFloored) } ?: status.pct,
            barPct = usage?.let { minOf(100L, maxOf(status.barPct, it.pctFloored)) } ?: status.barPct,
            status = usage?.let {
                when {
                    it.isOver -> BudgetTrafficStatus.OVER
                    it.warn -> BudgetTrafficStatus.WARN
                    else -> BudgetTrafficStatus.OK
                }
            } ?: status.status,
            daysOverPace = daysOverPace,
        )
    }.sortedWith(
        compareByDescending<CategoryBudgetCardRow> { it.pct }.thenBy { it.category },
    )

    val unbudgeted = Money.CATEGORIES.filter { !((categoryLimitsPaise[it] ?: 0L) > 0L) }
    return CategoryBudgetsCard(rows = rows, unbudgetedCategories = unbudgeted)
}

/** One category-budget row's legend, e.g. `₹1,200 / ₹2,000 (60%) · 2d over pace`. */
fun categoryBudgetLegend(row: CategoryBudgetCardRow, stealth: Boolean): String {
    val spent = formatInsightsMoney(row.spendPaise, stealth)
    val limit = formatInsightsMoney(row.limitPaise, stealth)
    return buildString {
        append("$spent / $limit (${row.pct}%)")
        if (row.daysOverPace >= 1L) append(" · ${row.daysOverPace}d over pace")
    }
}

/** One at-risk budget strip: status color never carries the verdict alone. */
data class BudgetAlertStrip(
    val category: String,
    val status: BudgetTrafficStatus,
    val verdict: String,
    val detail: String,
)

/** Cap on the at-risk strips above the donut; the rest stay in Category Budgets. */
const val BUDGET_ALERT_MAX_STRIPS = 3

/**
 * At-risk strips from the budget card: WARN and OVER rows only, already sorted
 * by percent. The verdict is spelled out in words and stealth masks every
 * figure while keeping the percentage.
 */
fun buildBudgetAlertStrips(
    card: CategoryBudgetsCard,
    stealth: Boolean,
    limit: Int = BUDGET_ALERT_MAX_STRIPS,
): List<BudgetAlertStrip> = card.rows
    .filter { it.status == BudgetTrafficStatus.OVER || it.status == BudgetTrafficStatus.WARN }
    .take(limit.coerceAtLeast(0))
    .map { row ->
        when (row.status) {
            BudgetTrafficStatus.OVER -> {
                val overPaise = (row.spendPaise - row.limitPaise).coerceAtLeast(0L)
                BudgetAlertStrip(
                    category = row.category,
                    status = row.status,
                    verdict = "Over budget",
                    detail = if (stealth) {
                        "${row.pct}% of limit"
                    } else {
                        "${formatInsightsMoney(overPaise, false)} over limit"
                    },
                )
            }
            BudgetTrafficStatus.WARN -> {
                val leftPaise = (row.limitPaise - row.spendPaise).coerceAtLeast(0L)
                BudgetAlertStrip(
                    category = row.category,
                    status = row.status,
                    verdict = "Near limit",
                    detail = if (stealth) {
                        "${row.pct}% of limit"
                    } else {
                        "${row.pct}% used · ${formatInsightsMoney(leftPaise, false)} left"
                    },
                )
            }
            BudgetTrafficStatus.OK -> error("OK rows are filtered before mapping")
        }
    }

/** Quick templates from the JS card (category name to monthly limit in paise). */
val CATEGORY_BUDGET_TEMPLATES: List<Pair<String, Long>> = listOf(
    "Food" to 500_000L,
    "Transport" to 200_000L,
    "Shopping" to 300_000L,
)

/** `Food ₹5,000` chip label, keeping the JS rupee rendering for template chips. */
fun categoryBudgetTemplateLabel(category: String, limitPaise: Long): String =
    "$category ${Money.formatPaiseWhole(limitPaise)}"

// ---- Share + budget-edit actions ----

/** Editor chip label for a budget kind (JS KIND_OPTIONS order: Limit, Expected, Target). */
fun budgetKindLabel(kind: BudgetKind): String = when (kind) {
    BudgetKind.LIMIT -> "Limit"
    BudgetKind.EXPECTED -> "Expected"
    BudgetKind.TARGET -> "Target"
}

/**
 * JS `handleDonutSharePress`: the trailing donut window maps to the calendar
 * period the share card actually renders (week from Monday, calendar
 * month/year), so the shared summary is never mistaken for the chart's
 * trailing range.
 */
fun shareCardPeriodFor(period: InsightsPeriod): ShareCardPeriod = when (period) {
    InsightsPeriod.WEEK -> ShareCardPeriod.WEEK
    InsightsPeriod.MONTH -> ShareCardPeriod.MONTH
    InsightsPeriod.YEAR -> ShareCardPeriod.YEAR
}

/**
 * Editable budget form seeded from an existing row (or a fresh LIMIT for an
 * unbudgeted category). Category is fixed by the row the user tapped.
 */
data class BudgetEditDraft(
    val category: String,
    val kind: BudgetKind,
    val amountText: String,
    val cycleStartDayText: String,
    val rolloverEnabled: Boolean,
)

fun budgetEditDraft(
    category: String,
    existing: BudgetRow?,
    fallbackPaise: Long? = null,
): BudgetEditDraft = BudgetEditDraft(
    category = category,
    kind = existing?.kind ?: BudgetKind.LIMIT,
    amountText = planRupeesText(existing?.basePaise ?: fallbackPaise),
    cycleStartDayText = (existing?.cycleStartDay ?: 1L).toString(),
    rolloverEnabled = existing?.rolloverEnabled ?: false,
)

/** The store accepts a cycle start day in 1..28; anything else snaps to 1. */
fun budgetCycleDay(text: String): Long =
    text.trim().toIntOrNull()?.takeIf { it in 1..28 }?.toLong() ?: 1L

/**
 * Valid draft to a persistable row: a positive amount is required, rollover is
 * kept only for LIMIT rows, and id/createdAt/active are reused from the
 * existing row when editing. Null means the draft is not savable.
 */
fun budgetDraftToRow(
    draft: BudgetEditDraft,
    existing: BudgetRow?,
    nowMs: Long,
    newId: String = planRowId("insights-budget", nowMs),
): BudgetRow? {
    val basePaise = parseRupeesToPaise(draft.amountText) ?: return null
    return BudgetRow(
        id = existing?.id ?: newId,
        category = draft.category,
        kind = draft.kind,
        basePaise = basePaise,
        rolloverEnabled = draft.kind == BudgetKind.LIMIT && draft.rolloverEnabled,
        cycleStartDay = budgetCycleDay(draft.cycleStartDayText),
        createdAtMs = existing?.createdAtMs ?: nowMs,
        active = existing?.active ?: true,
    )
}

// ---- Donut scrub ----

/**
 * Clockwise angle from 12 o'clock for a touch at ([x], [y]) inside a ring
 * centred at ([centerX], [centerY]). Same convention the ring draws with:
 * arcs start at -90 degrees and sweep clockwise.
 */
fun donutAngleDegrees(x: Float, y: Float, centerX: Float, centerY: Float): Double =
    (Math.toDegrees(atan2((y - centerY).toDouble(), (x - centerX).toDouble())) + 90.0 + 360.0) % 360.0

/**
 * Slice index under [degrees], using the same cumulative sweeps the ring draws
 * (`amount / total * 360`). Returns -1 when there is nothing to select; slices
 * with a zero sweep are skipped.
 */
fun donutSliceIndex(
    degrees: Double,
    rows: List<InsightsDonutRow>,
    grandTotalPaise: Long,
): Int {
    if (rows.isEmpty() || grandTotalPaise <= 0L) return -1
    val normalized = ((degrees % 360.0) + 360.0) % 360.0
    var cumulative = 0.0
    rows.forEachIndexed { index, row ->
        val sweep = row.amountPaise.toDouble() / grandTotalPaise.toDouble() * 360.0
        if (sweep > 0.0 && normalized >= cumulative && normalized < cumulative + sweep) return index
        cumulative += sweep
    }
    return rows.lastIndex
}

/** Floating callout text for a scrubbed slice: `Food · ₹1,234 · 42%`. */
fun donutScrubLabel(row: InsightsDonutRow, stealth: Boolean): String =
    "${row.category} · ${formatInsightsMoney(row.amountPaise, stealth)} · ${row.pct}%"
