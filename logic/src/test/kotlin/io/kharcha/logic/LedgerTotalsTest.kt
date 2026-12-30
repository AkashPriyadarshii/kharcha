package io.kharcha.logic

import org.junit.Test
import org.junit.Assert.assertEquals

class LedgerTotalsTest {
    private fun tx(
        category: String = "Food",
        amountPaise: Long = 10000L,
        isIncome: Boolean = false,
        isDeleted: Boolean = false,
        deleted: Boolean = false,
        paymentMethod: String? = null,
    ) = TotalableTransaction(
        category = category,
        amountPaise = amountPaise,
        isIncome = isIncome,
        isDeleted = isDeleted,
        deleted = deleted,
        paymentMethod = paymentMethod,
    )

    @Test
    fun `mixed spent and income sums`() {
        val totals = computeFilteredTotals(
            listOf(
                tx(amountPaise = 45000L),
                tx(category = "Groceries", amountPaise = 5000L),
                tx(category = "Income", amountPaise = 5000000L, isIncome = true),
            ),
        )
        assertEquals(FilteredTotals(spentPaise = 50000L, incomePaise = 5000000L, count = 3), totals)
    }

    @Test
    fun `Transfer excluded from both spent and income`() {
        val totals = computeFilteredTotals(
            listOf(
                tx(category = "Transfer", amountPaise = 120000L),
                tx(category = "Transfer", amountPaise = 90000L, isIncome = true),
                tx(amountPaise = 10000L),
            ),
        )
        assertEquals(FilteredTotals(spentPaise = 10000L, incomePaise = 0L, count = 3), totals)
    }

    @Test
    fun `TRANSFER paymentMethod excluded even when category is Other`() {
        val totals = computeFilteredTotals(
            listOf(
                tx(category = "Other", amountPaise = 120000L, paymentMethod = "TRANSFER"),
                tx(category = "Other", amountPaise = 90000L, isIncome = true, paymentMethod = "TRANSFER"),
                tx(amountPaise = 10000L),
            ),
        )
        assertEquals(FilteredTotals(spentPaise = 10000L, incomePaise = 0L, count = 3), totals)
    }

    @Test
    fun `deleted excluded from money totals`() {
        val totals = computeFilteredTotals(
            listOf(
                tx(amountPaise = 45000L, isDeleted = true),
                tx(amountPaise = 200000L, isIncome = true, isDeleted = true),
                tx(amountPaise = 5000L),
            ),
        )
        assertEquals(FilteredTotals(spentPaise = 5000L, incomePaise = 0L, count = 3), totals)
    }

    @Test
    fun `empty input is all zeros`() {
        assertEquals(FilteredTotals(spentPaise = 0L, incomePaise = 0L, count = 0), computeFilteredTotals(emptyList()))
    }

    @Test
    fun `non-positive amounts are excluded from sums`() {
        val totals = computeFilteredTotals(
            listOf(
                tx(amountPaise = 0L),
                tx(amountPaise = -5000L),
                tx(amountPaise = -9000L, isIncome = true),
                tx(amountPaise = 12000L),
            ),
        )
        assertEquals(FilteredTotals(spentPaise = 12000L, incomePaise = 0L, count = 4), totals)
    }

    @Test(expected = ArithmeticException::class)
    fun `spent overflow throws ArithmeticException`() {
        computeFilteredTotals(listOf(tx(amountPaise = Long.MAX_VALUE), tx(amountPaise = 1L)))
    }

    @Test(expected = ArithmeticException::class)
    fun `income overflow throws ArithmeticException`() {
        computeFilteredTotals(
            listOf(tx(amountPaise = Long.MAX_VALUE, isIncome = true), tx(amountPaise = 1L, isIncome = true)),
        )
    }
}
