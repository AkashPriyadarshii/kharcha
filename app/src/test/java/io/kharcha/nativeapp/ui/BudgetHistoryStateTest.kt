package io.kharcha.nativeapp.ui

import io.kharcha.data.BudgetKind
import io.kharcha.data.BudgetRow
import io.kharcha.logic.BudgetTrafficStatus
import io.kharcha.logic.BudgetUsage
import io.kharcha.logic.BudgetWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class BudgetHistoryStateTest {

    private val zone: ZoneId = ZoneId.systemDefault()

    private fun localMs(y: Int, m: Int, d: Int, hour: Int = 12): Long =
        LocalDate.of(y, m, d).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun dayOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    private fun budget(
        category: String = "Food",
        kind: BudgetKind = BudgetKind.LIMIT,
        basePaise: Long = 100_000L,
        rolloverEnabled: Boolean = false,
        cycleStartDay: Long = 1L,
        createdAtMs: Long = 0L,
    ) = BudgetRow("bud1", category, kind, basePaise, rolloverEnabled, cycleStartDay, createdAtMs, true)

    private fun tx(
        amountPaise: Long,
        timestampMs: Long,
        category: String = "Food",
        isIncome: Boolean = false,
        paymentMethod: String? = null,
        isDeleted: Boolean = false,
    ) = PlanTx(
        id = "t-$timestampMs-$amountPaise-$category",
        amountPaise = amountPaise,
        isIncome = isIncome,
        category = category,
        merchant = "",
        paymentMethod = paymentMethod,
        timestampMs = timestampMs,
        isDeleted = isDeleted,
    )

    private fun history(
        budget: BudgetRow = budget(),
        txs: List<PlanTx> = emptyList(),
        nowMs: Long = localMs(2026, 3, 15),
        cycleDay: Long = budget.cycleStartDay,
        cycleCount: Int = DEFAULT_BUDGET_HISTORY_CYCLES,
    ): List<BudgetCycleRow> = budgetCycleHistory(budget, txs, nowMs, cycleDay, cycleCount)

    // ---- Cycle generation ----

    @Test
    fun generatesSixCyclesNewestFirstAcrossMonthBoundaries() {
        val rows = history(nowMs = localMs(2026, 3, 15))
        assertEquals(
            listOf(
                LocalDate.of(2026, 3, 1),
                LocalDate.of(2026, 2, 1),
                LocalDate.of(2026, 1, 1),
                LocalDate.of(2025, 12, 1),
                LocalDate.of(2025, 11, 1),
                LocalDate.of(2025, 10, 1),
            ),
            rows.map { dayOf(it.startMs) },
        )
        assertTrue(rows.first().isCurrent)
        assertEquals(1, rows.count { it.isCurrent })
        // Contiguous windows: each older cycle ends exactly where the newer starts.
        rows.zipWithNext().forEach { (newer, older) ->
            assertEquals(newer.startMs, older.endMsExclusive)
        }
    }

    @Test
    fun historyStopsAtBudgetCreation() {
        val rows = history(
            budget = budget(createdAtMs = localMs(2026, 2, 10)),
            nowMs = localMs(2026, 3, 15),
        )
        assertEquals(
            listOf(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 2, 1)),
            rows.map { dayOf(it.startMs) },
        )
    }

    @Test
    fun cycleDay28SpansShortFebruaryThroughPortedHelper() {
        val rows = history(budget = budget(cycleStartDay = 28L), nowMs = localMs(2026, 2, 27))
        assertEquals(LocalDate.of(2026, 1, 28), dayOf(rows.first().startMs))
        assertEquals(LocalDate.of(2026, 2, 28), dayOf(rows.first().endMsExclusive))
    }

    @Test
    fun cycleDay31IsRejectedNotClamped() {
        // The ported helper's contract is 1..28 (the budget sanitizer keeps stored
        // rows in range); 31 must not be re-clamped to 28 by this layer.
        val now = localMs(2026, 3, 15)
        assertNull(BudgetWindows.budgetWindowFor(now, 31))
        assertTrue(history(budget = budget(cycleStartDay = 31L), nowMs = now).isEmpty())
    }

    @Test
    fun emptyHistoryForInvalidCycleDayZeroCountOrUnsafeDay() {
        val now = localMs(2026, 3, 15)
        assertTrue(history(budget = budget(cycleStartDay = 0L), nowMs = now).isEmpty())
        assertTrue(history(nowMs = now, cycleCount = 0).isEmpty())
        // 2^32 + 1 truncates to 1 as Int; the exact Long -> Int guard rejects it.
        assertTrue(history(nowMs = now, cycleDay = 4_294_967_297L).isEmpty())
    }

    // ---- Spend, carry and status ----

    @Test
    fun spentCountsOnlyMatchingLiveExpensesInsideEachCycle() {
        val rows = history(
            txs = listOf(
                tx(30_000L, localMs(2026, 3, 5)),
                tx(20_000L, localMs(2026, 2, 10)),
                tx(9_999L, localMs(2026, 3, 6), category = "Travel"),
                tx(9_999L, localMs(2026, 3, 6), isIncome = true),
                tx(9_999L, localMs(2026, 3, 6), paymentMethod = "TRANSFER"),
                tx(9_999L, localMs(2026, 3, 6), category = "Transfer"),
                tx(9_999L, localMs(2026, 3, 6), isDeleted = true),
            ),
            nowMs = localMs(2026, 3, 15),
        )
        assertEquals(30_000L, rows[0].spentPaise)
        assertEquals(20_000L, rows[1].spentPaise)
        assertEquals(0L, rows[2].spentPaise)
    }

    @Test
    fun rolloverCarryIsSingleStepFromThePreviousCycleAndClampedToBase() {
        val rows = history(
            budget = budget(rolloverEnabled = true),
            txs = listOf(tx(250_000L, localMs(2026, 1, 10))),
            nowMs = localMs(2026, 3, 15),
        )
        val feb = rows.first { dayOf(it.startMs) == LocalDate.of(2026, 2, 1) }
        val mar = rows.first { dayOf(it.startMs) == LocalDate.of(2026, 3, 1) }
        // January overspent 2.5x the base: February's carry is clamped to -base.
        assertEquals(-100_000L, feb.carryPaise!!)
        assertEquals(0L, feb.limitPaise)
        // Single-step: February spent nothing, so March carries the full base,
        // not January's accumulated overspend.
        assertEquals(100_000L, mar.carryPaise!!)
        assertEquals(200_000L, mar.limitPaise)
    }

    @Test
    fun carryIsNullWhenRolloverIsDisabled() {
        val rows = history(
            txs = listOf(tx(10_000L, localMs(2026, 2, 10))),
            nowMs = localMs(2026, 3, 15),
        )
        assertTrue(rows.all { it.carryPaise == null })
    }

    @Test
    fun statusMapsOverWarnAndOk() {
        assertEquals(BudgetTrafficStatus.OVER, budgetCycleStatus(BudgetUsage(120L, true, false)))
        assertEquals(BudgetTrafficStatus.WARN, budgetCycleStatus(BudgetUsage(85L, false, true)))
        assertEquals(BudgetTrafficStatus.OK, budgetCycleStatus(BudgetUsage(50L, false, false)))
        assertEquals(BudgetTrafficStatus.OK, budgetCycleStatus(null))
    }

    @Test
    fun pastCyclesNeverWarnButStillReportOverLimit() {
        val rows = history(
            txs = listOf(
                tx(85_000L, localMs(2026, 2, 10)),
                tx(150_000L, localMs(2026, 1, 10)),
            ),
            nowMs = localMs(2026, 3, 15),
        )
        val feb = rows.first { dayOf(it.startMs) == LocalDate.of(2026, 2, 1) }
        val jan = rows.first { dayOf(it.startMs) == LocalDate.of(2026, 1, 1) }
        // A finished cycle has fully elapsed, so the "ahead of pace" warning is off.
        assertEquals(BudgetTrafficStatus.OK, feb.status)
        assertEquals(BudgetTrafficStatus.OVER, jan.status)
    }

    @Test
    fun currentCycleWarnsWhenSpendIsAheadOfElapsedTime() {
        val now = localMs(2026, 3, 5)
        val rows = history(txs = listOf(tx(85_000L, now)), nowMs = now)
        assertEquals(BudgetTrafficStatus.WARN, rows[0].status)
        assertEquals(85L, rows[0].pctFloored)
        assertEquals(85L, rows[0].barPct)
    }

    @Test
    fun barIsCappedAt100WhileFlooredPctCanExceed() {
        val rows = history(
            txs = listOf(tx(250_000L, localMs(2026, 3, 5))),
            nowMs = localMs(2026, 3, 15),
        )
        assertEquals(250L, rows[0].pctFloored)
        assertEquals(100L, rows[0].barPct)
        assertEquals(BudgetTrafficStatus.OVER, rows[0].status)
    }

    // ---- Labels ----

    @Test
    fun labelsSpanTheInclusiveLastDayAndShowYearsOnlyWhenCrossing() {
        val march = BudgetWindows.budgetWindowFor(localMs(2026, 3, 15), 1)!!
        assertEquals("1 Mar – 31 Mar", budgetCycleLabel(march.startMs, march.endMsExclusive))
        val crossing = BudgetWindows.budgetWindowFor(localMs(2026, 1, 10), 15)!!
        assertEquals("15 Dec 2025 – 14 Jan 2026", budgetCycleLabel(crossing.startMs, crossing.endMsExclusive))
    }

    @Test
    fun statusLabelsAreSingleEnglishWording() {
        assertEquals("Within limit", budgetCycleStatusLabel(BudgetTrafficStatus.OK))
        assertEquals("Near limit", budgetCycleStatusLabel(BudgetTrafficStatus.WARN))
        assertEquals("Over limit", budgetCycleStatusLabel(BudgetTrafficStatus.OVER))
    }
}
