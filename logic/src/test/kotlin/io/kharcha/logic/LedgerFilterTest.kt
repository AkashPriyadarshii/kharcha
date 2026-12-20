package io.kharcha.logic

import java.util.Calendar
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame

class LedgerFilterTest {
    private val sample = listOf(
        FilterableTransaction(
            id = 1L,
            merchant = "Swiggy",
            category = "Food",
            amountPaise = 45000L,
            isIncome = false,
            paymentMethod = "UPI",
            needsReview = false,
            note = "lunch #office",
            upiRef = "123456789012",
        ),
        FilterableTransaction(
            id = 2L,
            merchant = "Salary",
            category = "Income",
            amountPaise = 5000000L,
            isIncome = true,
            paymentMethod = "NEFT",
            needsReview = false,
            note = null,
            upiRef = null,
        ),
        FilterableTransaction(
            id = 3L,
            merchant = "Metro",
            category = "Transport",
            amountPaise = 4000L,
            isIncome = false,
            paymentMethod = "UPI_LITE",
            needsReview = true,
            note = "commute",
            upiRef = "999888777666",
        ),
        FilterableTransaction(
            id = 4L,
            merchant = "HDFC CC",
            category = "Transfer",
            amountPaise = 120000L,
            isIncome = false,
            paymentMethod = "RUPAY_CC",
            needsReview = false,
            note = "bill",
            upiRef = null,
        ),
    )

    private val sortable = listOf(
        FilterableTransaction(id = 11L, merchant = "Zeta", category = "Food", amountPaise = 30000L, isIncome = false, timestampMs = 3000L),
        FilterableTransaction(id = 12L, merchant = "alpha Mart", category = "Groceries", amountPaise = 10000L, isIncome = false, timestampMs = 1000L),
        FilterableTransaction(id = 13L, merchant = "Metro", category = "Transport", amountPaise = 20000L, isIncome = false, timestampMs = 2000L),
    )

    private fun day(y: Int, m: Int, d: Int, h: Int = 12): Long =
        Calendar.getInstance().apply {
            clear()
            set(y, m - 1, d, h, 0, 0)
        }.timeInMillis

    @Test
    fun `filters by category method and review chips`() {
        assertEquals(listOf(1L, 2L, 3L, 4L), filterTransactions(sample, "", LedgerFilterId.ALL).map { it.id })
        assertEquals(listOf(1L, 3L, 4L), filterTransactions(sample, "", LedgerFilterId.DEBIT).map { it.id })
        assertEquals(listOf(2L), filterTransactions(sample, "", LedgerFilterId.INCOME).map { it.id })
        assertEquals(listOf(4L), filterTransactions(sample, "", LedgerFilterId.TRANSFER).map { it.id })
        assertEquals(listOf(4L), filterTransactions(sample, "", LedgerFilterId.RUPAY).map { it.id })
        assertEquals(listOf(3L), filterTransactions(sample, "", LedgerFilterId.LITE).map { it.id })
        assertEquals(listOf(3L), filterTransactions(sample, "", LedgerFilterId.REVIEW).map { it.id })
    }

    @Test
    fun `unsorted uses isUnsortedTx and review unchanged`() {
        val txs = listOf(
            FilterableTransaction(id = 1L, merchant = "Store", category = "Other", amountPaise = 10000L, isIncome = false, paymentMethod = "UPI", needsReview = false, timestampMs = 1000L),
            FilterableTransaction(id = 2L, merchant = "Store", category = "Food", amountPaise = 10000L, isIncome = false, paymentMethod = "UPI", needsReview = true, timestampMs = 1000L),
            FilterableTransaction(id = 3L, merchant = "Store", category = "Other", amountPaise = 10000L, isIncome = false, paymentMethod = "UPI", needsReview = true, timestampMs = 1000L),
            FilterableTransaction(id = 4L, merchant = "Store", category = "Food", amountPaise = 10000L, isIncome = false, paymentMethod = "UPI", needsReview = false, timestampMs = 1000L),
            FilterableTransaction(id = 5L, merchant = "Store", category = "Other", amountPaise = 10000L, isIncome = true, paymentMethod = "UPI", needsReview = false, timestampMs = 1000L),
            FilterableTransaction(id = 6L, merchant = "Store", category = "Other", amountPaise = 10000L, isIncome = false, paymentMethod = "TRANSFER", needsReview = false, timestampMs = 1000L),
            FilterableTransaction(id = 7L, merchant = "Store", category = "Transfer", amountPaise = 10000L, isIncome = false, paymentMethod = "UPI", needsReview = true, timestampMs = 1000L),
            FilterableTransaction(id = 8L, merchant = "Store", category = "Other", amountPaise = 10000L, isIncome = false, paymentMethod = "UPI", needsReview = false, isDeleted = true, timestampMs = 1000L),
        )
        assertEquals(listOf(1L, 2L, 3L), filterTransactions(txs, "", LedgerFilterId.UNSORTED).map { it.id })
        assertEquals(listOf(2L, 3L, 7L), filterTransactions(txs, "", LedgerFilterId.REVIEW).map { it.id })
    }

    @Test
    fun `multi-token search matches merchant note upiRef and amount`() {
        assertEquals(listOf(1L), filterTransactions(sample, "swiggy #office", LedgerFilterId.ALL).map { it.id })
        assertEquals(listOf(3L), filterTransactions(sample, "999888", LedgerFilterId.ALL).map { it.id })
        assertEquals(listOf(1L), filterTransactions(sample, "450", LedgerFilterId.ALL).map { it.id })
        assertEquals(emptyList<Long>(), filterTransactions(sample, "swiggy 999", LedgerFilterId.ALL).map { it.id })
    }

    @Test
    fun `filters by exact category when provided`() {
        assertEquals(listOf(1L), filterTransactions(sample, "", LedgerFilterId.ALL, "Food").map { it.id })
        assertEquals(listOf(3L), filterTransactions(sample, "", LedgerFilterId.ALL, "Transport").map { it.id })
        assertEquals(listOf(1L, 2L, 3L, 4L), filterTransactions(sample, "", LedgerFilterId.ALL, null).map { it.id })
    }

    @Test
    fun `sortTransactions orders correctly and does not mutate input`() {
        assertEquals(listOf(11L, 13L, 12L), sortTransactions(sortable, LedgerSortKey.NEWEST).map { it.id })
        assertEquals(listOf(12L, 13L, 11L), sortTransactions(sortable, LedgerSortKey.OLDEST).map { it.id })
        assertEquals(listOf(11L, 13L, 12L), sortTransactions(sortable, LedgerSortKey.AMOUNT_DESC).map { it.id })
        assertEquals(listOf(12L, 13L, 11L), sortTransactions(sortable, LedgerSortKey.AMOUNT_ASC).map { it.id })
        assertEquals(listOf(12L, 13L, 11L), sortTransactions(sortable, LedgerSortKey.NAME).map { it.id })

        val before = sortable.map { it.id }
        val result = sortTransactions(sortable, LedgerSortKey.AMOUNT_DESC)
        assertEquals(before, sortable.map { it.id })
        assertNotSame(sortable, result)
    }

    @Test
    fun `sortTransactions is stable for equal keys`() {
        val ties = listOf(
            FilterableTransaction(id = 21L, merchant = "Same", category = "Food", amountPaise = 5000L, isIncome = false, timestampMs = 5000L),
            FilterableTransaction(id = 22L, merchant = "Same", category = "Food", amountPaise = 5000L, isIncome = false, timestampMs = 5000L),
            FilterableTransaction(id = 23L, merchant = "Same", category = "Food", amountPaise = 5000L, isIncome = false, timestampMs = 5000L),
        )
        for (key in LedgerSortKey.entries) {
            assertEquals(key.name, listOf(21L, 22L, 23L), sortTransactions(ties, key).map { it.id })
        }
    }

    @Test
    fun `dateKey keeps only txs on that local date`() {
        val txs = listOf(
            FilterableTransaction(id = 1L, merchant = "A", category = "Food", amountPaise = 100L, isIncome = false, timestampMs = day(2026, 12, 13, 0)),
            FilterableTransaction(id = 2L, merchant = "B", category = "Food", amountPaise = 100L, isIncome = false, timestampMs = day(2026, 12, 13, 23)),
            FilterableTransaction(id = 3L, merchant = "C", category = "Food", amountPaise = 100L, isIncome = false, timestampMs = day(2026, 12, 14, 0)),
            FilterableTransaction(id = 4L, merchant = "D", category = "Food", amountPaise = 100L, isIncome = false, timestampMs = day(2026, 12, 12, 23)),
            FilterableTransaction(id = 5L, merchant = "E", category = "Food", amountPaise = 100L, isIncome = false, timestampMs = null),
        )
        assertEquals(listOf(1L, 2L), filterTransactions(txs, "", LedgerFilterId.ALL, null, "2026-12-13").map { it.id })
        assertEquals(emptyList<Long>(), filterTransactions(txs, "", LedgerFilterId.ALL, null, "2026-12-25").map { it.id })
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), filterTransactions(txs, "", LedgerFilterId.ALL, null, null).map { it.id })
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), filterTransactions(txs, "", LedgerFilterId.ALL, null, "").map { it.id })
        assertEquals(emptyList<Long>(), filterTransactions(txs, "a", LedgerFilterId.INCOME, null, "2026-12-13").map { it.id })
    }

    @Test
    fun `parseLedgerDateKey valid key to local midnight and malformed to null`() {
        assertEquals(day(2026, 12, 13, 0), parseLedgerDateKey("2026-12-13"))
        assertNull(parseLedgerDateKey(""))
        assertNull(parseLedgerDateKey(null))
        assertNull(parseLedgerDateKey("13-12-2026"))
        assertNull(parseLedgerDateKey("2026-13-01"))
        assertNull(parseLedgerDateKey("2026-02-31"))
        assertNull(parseLedgerDateKey("2026-12-13x"))
    }

    @Test
    fun `reconcileSelectedIds prunes missing IDs and returns same reference when unchanged`() {
        val prev = setOf(1L, 2L, 99L)
        val next = reconcileSelectedIds(prev, listOf(sample[0], sample[2]))
        assertEquals(setOf(1L), next)

        val unchanged = setOf(1L, 3L)
        assertSame(unchanged, reconcileSelectedIds(unchanged, listOf(sample[0], sample[2])))
    }
}
