package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mirrors `src/utils/unsorted.test.mjs` case for case. */
class UnsortedTest {
    private fun tx(
        id: Long = 1L,
        category: String = "Other",
        isIncome: Boolean = false,
        isDeleted: Boolean = false,
        needsReview: Boolean = false,
        timestampMs: Long = 1000L,
        paymentMethod: String? = null,
    ) = FilterableTransaction(
        id = id,
        merchant = "Store",
        category = category,
        amountPaise = 10000L,
        isIncome = isIncome,
        paymentMethod = paymentMethod,
        needsReview = needsReview,
        isDeleted = isDeleted,
        timestampMs = timestampMs,
    )

    @Test
    fun `Other expense is queued, categorized reviewed expense is queued`() {
        assertTrue(isUnsortedTx(tx()))
        assertTrue(isUnsortedTx(tx(category = "Food", needsReview = true)))
        assertTrue(isUnsortedTx(tx(category = "Other", needsReview = true)))
    }

    @Test
    fun `excludes income, Transfer, deleted, and categorized clean expenses`() {
        assertFalse(isUnsortedTx(tx(isIncome = true)))
        assertFalse(isUnsortedTx(tx(isIncome = true, needsReview = true)))
        assertFalse(isUnsortedTx(tx(category = "Transfer")))
        assertFalse(isUnsortedTx(tx(category = "Transfer", needsReview = true)))
        assertFalse(isUnsortedTx(tx(isDeleted = true)))
        assertFalse(isUnsortedTx(tx(isDeleted = true, needsReview = true)))
        assertFalse(isUnsortedTx(tx(category = "Food")))
    }

    @Test
    fun `TRANSFER paymentMethod excluded even when category is Other (legacy rows)`() {
        assertFalse(isUnsortedTx(tx(category = "Other", paymentMethod = "TRANSFER")))
        assertFalse(isUnsortedTx(tx(category = "Other", needsReview = true, paymentMethod = "TRANSFER")))
    }

    @Test
    fun `selectUnsortedQueue filters and sorts oldest first`() {
        val queue = selectUnsortedQueue(
            listOf(
                tx(id = 3L, timestampMs = 3000L),
                tx(id = 1L, timestampMs = 1000L, category = "Food", needsReview = true),
                tx(id = 99L, timestampMs = 500L, category = "Food"),
                tx(id = 2L, timestampMs = 2000L),
                tx(id = 4L, timestampMs = 4000L, isIncome = true),
            ),
        )
        assertEquals(listOf(1L, 2L, 3L), queue.map { it.id })
    }

    @Test
    fun `empty input and no matches yield an empty queue without mutating input`() {
        assertEquals(emptyList<FilterableTransaction>(), selectUnsortedQueue(emptyList()))
        val input = listOf(tx(id = 1L, category = "Food"))
        assertEquals(emptyList<FilterableTransaction>(), selectUnsortedQueue(input))
        val mutable = listOf(tx(id = 2L, timestampMs = 2000L), tx(id = 1L, timestampMs = 1000L))
        selectUnsortedQueue(mutable)
        assertEquals(listOf(2L, 1L), mutable.map { it.id })
    }
}
