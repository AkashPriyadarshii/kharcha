package io.kharcha.nativeapp.widget

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetStateTest {

    private val ist = ZoneId.of("Asia/Kolkata")

    // 2024-01-01T00:00+05:30 == 2023-12-31T18:30Z
    private val istMidnight = 1_704_047_400_000L
    private val istNextMidnight = istMidnight + 86_400_000L
    private val now = istMidnight + 2_600_000L // 00:43:20 IST

    private fun tx(
        id: Long,
        amountPaise: Long,
        timestampMs: Long,
        isIncome: Boolean = false,
        category: String = "Food",
        paymentMethod: String? = null,
        isDeleted: Boolean = false,
        merchant: String = "Shop",
    ) = WidgetTx(id, merchant, amountPaise, isIncome, category, paymentMethod, isDeleted, timestampMs)

    // ---- Formatting ----

    @Test
    fun widgetAmountFormatsPaiseAndHidesUnderStealth() {
        assertEquals("₹123.45", widgetAmount(12345, stealth = false))
        assertEquals("+₹123.45", widgetAmount(12345, stealth = false, showPlus = true))
        assertEquals(MASKED_AMOUNT, widgetAmount(12345, stealth = true))
    }

    @Test
    fun todaySpendTextMasksWhenStealth() {
        val state = SummaryWidgetState(todaySpendPaise = 12345, budget = WidgetBudgetSlice(0, 0))
        assertEquals("₹123.45", todaySpendText(state, stealth = false))
        assertEquals(MASKED_AMOUNT, todaySpendText(state, stealth = true))
    }

    @Test
    fun summaryBudgetTextCoversEmptyStealthAndNormal() {
        val empty = SummaryWidgetState(0, WidgetBudgetSlice(0, 0))
        assertEquals("No budget set", summaryBudgetText(empty, stealth = false))

        val half = SummaryWidgetState(0, WidgetBudgetSlice(50_000, 100_000))
        assertEquals("50% · ₹500 of ₹1,000", summaryBudgetText(half, stealth = false))
        assertEquals("Budget hidden", summaryBudgetText(half, stealth = true))
    }

    @Test
    fun recentMerchantTrimsAndFallsBack() {
        assertEquals("Swiggy", recentMerchant(tx(1, 100, 0, merchant = "  Swiggy ")))
        assertEquals("Unknown", recentMerchant(tx(1, 100, 0, merchant = "   ")))
    }

    @Test
    fun recentAmountTextSignsIncomeAndMasksWhenStealth() {
        assertEquals("₹123.45", recentAmountText(tx(1, 12345, 0), stealth = false))
        assertEquals("+₹500", recentAmountText(tx(1, 50000, 0, isIncome = true), stealth = false))
        assertEquals(MASKED_AMOUNT, recentAmountText(tx(1, 12345, 0), stealth = true))
    }

    // ---- Ledger reads ----

    @Test
    fun isCountedExpenseRejectsIncomeTransferDeletedAndNonPositive() {
        assertTrue(isCountedExpense(tx(1, 100, now)))
        assertFalse(isCountedExpense(tx(1, 100, now, isIncome = true)))
        assertFalse(isCountedExpense(tx(1, 100, now, category = " Transfer ")))
        assertFalse(isCountedExpense(tx(1, 100, now, paymentMethod = "TRANSFER")))
        assertFalse(isCountedExpense(tx(1, 100, now, isDeleted = true)))
        assertFalse(isCountedExpense(tx(1, 0, now)))
    }

    @Test
    fun dayRangeUsesLocalMidnight() {
        assertEquals(DayRange(istMidnight, istNextMidnight), dayRange(now, ist))
    }

    @Test
    fun todaySpendCountsOnlyTheLocalDay() {
        val txs = listOf(
            tx(1, 1_000, istMidnight), // exactly 00:00 counts
            tx(2, 2_500, now),
            tx(3, 999, istMidnight - 1), // yesterday 23:59:59.999
            tx(4, 999, istNextMidnight), // tomorrow 00:00 (exclusive end)
            tx(5, 999, now, isIncome = true),
            tx(6, 999, now, category = "Transfer"),
            tx(7, 999, now, isDeleted = true),
        )
        assertEquals(3_500L, todaySpendPaise(txs, now, ist))
    }

    @Test
    fun todaySpendIsZeroWhenEmpty() {
        assertEquals(0L, todaySpendPaise(emptyList(), now, ist))
    }

    @Test
    fun spendInRangeSaturatesOnOverflow() {
        val txs = listOf(
            tx(1, Long.MAX_VALUE - 1, now),
            tx(2, 10, now),
        )
        assertEquals(Long.MAX_VALUE, spendInRange(txs, istMidnight, istNextMidnight))
    }

    @Test
    fun recentTransactionsAreNewestFirstLiveAndCapped() {
        val txs = listOf(
            tx(1, 100, 100),
            tx(2, 100, 300),
            tx(3, 100, 200),
            tx(4, 100, 400, isDeleted = true),
            tx(5, 100, 50),
        )
        assertEquals(listOf(2L, 3L, 1L), recentTransactions(txs).map { it.id })
        assertEquals(listOf(2L, 3L), recentTransactions(txs, limit = 2).map { it.id })
        assertEquals(emptyList<WidgetTx>(), recentTransactions(emptyList()))
        assertEquals(emptyList<WidgetTx>(), recentTransactions(txs, limit = 0))
    }

    // ---- Budget ring ----

    @Test
    fun budgetRingPercentClampsAndHandlesZeroLimit() {
        assertEquals(0, budgetRingPercent(0, 10_000))
        assertEquals(50, budgetRingPercent(5_000, 10_000))
        assertEquals(100, budgetRingPercent(10_000, 10_000))
        assertEquals(100, budgetRingPercent(15_000, 10_000))
        assertEquals(99, budgetRingPercent(9_949, 10_000))
        assertEquals(0, budgetRingPercent(5_000, 0))
        assertEquals(0, budgetRingPercent(-500, 10_000))
    }

    @Test
    fun summaryStateDerivesHasBudgetAndPercent() {
        val none = SummaryWidgetState(0, WidgetBudgetSlice(0, 0))
        assertFalse(none.hasBudget)
        assertEquals(0, none.budgetPercent)

        val half = SummaryWidgetState(0, WidgetBudgetSlice(50_000, 100_000))
        assertTrue(half.hasBudget)
        assertEquals(50, half.budgetPercent)
    }

    @Test
    fun aggregateBudgetsSumsPositiveSlicesOnly() {
        assertEquals(WidgetBudgetSlice(0, 0), aggregateBudgets(emptyList()))
        assertEquals(
            WidgetBudgetSlice(20_000, 100_000),
            aggregateBudgets(listOf(WidgetBudgetSlice(12_000, 50_000), WidgetBudgetSlice(8_000, 50_000))),
        )
        // Zero-limit slices are not budgets and must not dilute the meter.
        assertEquals(
            WidgetBudgetSlice(5_000, 10_000),
            aggregateBudgets(listOf(WidgetBudgetSlice(5_000, 0), WidgetBudgetSlice(5_000, 10_000))),
        )
    }

    @Test
    fun aggregateBudgetsSaturatesOnOverflow() {
        val sums = aggregateBudgets(
            listOf(WidgetBudgetSlice(Long.MAX_VALUE, 10), WidgetBudgetSlice(1, 10)),
        )
        assertEquals(Long.MAX_VALUE, sums.spentPaise)
        assertEquals(20L, sums.limitPaise)
    }

    // ---- Widget ids ----

    @Test
    fun widgetIdsNormalizesNullEmptyDuplicatesAndInvalid() {
        assertEquals(emptyList<Int>(), widgetIds(null))
        assertEquals(emptyList<Int>(), widgetIds(intArrayOf()))
        assertEquals(listOf(3, 1), widgetIds(intArrayOf(3, 1, 3, 0, -2, 1)))
    }
}
