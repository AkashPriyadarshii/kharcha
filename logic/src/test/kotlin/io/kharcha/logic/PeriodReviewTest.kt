package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class PeriodReviewTest {
    private fun at(y: Int, m: Int, d: Int, h: Int = 12): Long =
        LocalDateTime.of(y, m, d, h, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun tx(
        amountPaise: Long, isIncome: Boolean, category: String, timestampMs: Long,
        isDeleted: Boolean? = null, paymentMethod: String? = null,
    ) = PeriodReviewTx(amountPaise, isIncome, category, timestampMs, isDeleted, paymentMethod)

    @Test fun monthTotalsDeltaAndZeroCurrentCategory() {
        val txs = listOf(
            tx(10000, false, "Food", at(2026, 11, 5)),
            tx(5000, false, "Food", at(2026, 10, 5)),
            tx(3000, false, "Travel", at(2026, 10, 10)),
            tx(20000, true, "Salary", at(2026, 11, 1)),
            tx(9999, false, "Food", at(2026, 9, 5)),
        )
        val r = PeriodReviews.computePeriodReview(txs, PeriodKind.MONTH, at(2026, 11, 15))
        assertEquals(at(2026, 11, 1, 0), r.startMs)
        assertEquals(at(2026, 12, 1, 0), r.endMs)
        assertEquals(at(2026, 10, 1, 0), r.prevStartMs)
        assertEquals(at(2026, 11, 1, 0), r.prevEndMs)
        assertEquals(10000L, r.spentPaise)
        assertEquals(20000L, r.incomePaise)
        assertEquals(2, r.count)
        assertEquals(25L, r.spentDeltaPct)
        val food = r.entries.find { it.category == "Food" }
        val travel = r.entries.find { it.category == "Travel" }
        assertEquals(PeriodReviewEntry("Food", 10000, 5000), food)
        assertEquals(PeriodReviewEntry("Travel", 0, -3000), travel)
        assertEquals("Food", r.entries[0].category)
    }

    @Test fun weekMondayBoundary() {
        // 2026-11-16 is a Monday.
        val txs = listOf(
            tx(1000, false, "Food", at(2026, 11, 16, 0)),
            tx(2000, false, "Food", at(2026, 11, 22, 23)),
            tx(4000, false, "Food", at(2026, 11, 23, 0)),
            tx(8000, false, "Food", at(2026, 11, 15, 23)),
        )
        val r = PeriodReviews.computePeriodReview(txs, PeriodKind.WEEK, at(2026, 11, 18))
        assertEquals(at(2026, 11, 16, 0), r.startMs)
        assertEquals(at(2026, 11, 23, 0), r.endMs)
        assertEquals(at(2026, 11, 9, 0), r.prevStartMs)
        assertEquals(at(2026, 11, 16, 0), r.prevEndMs)
        assertEquals(3000L, r.spentPaise)
        // JS Math.round(-62.5) === -62 (ties toward +infinity; floor(x+0.5)).
        assertEquals(-62L, r.spentDeltaPct)
        assertEquals(2, r.count)
    }

    @Test fun yearWindow() {
        val txs = listOf(
            tx(5000, false, "Bills", at(2026, 1, 1, 0)),
            tx(7000, false, "Bills", at(2026, 12, 31, 23)),
            tx(9000, false, "Bills", at(2025, 6, 15)),
            tx(11000, false, "Bills", at(2027, 1, 1, 0)),
        )
        val r = PeriodReviews.computePeriodReview(txs, PeriodKind.YEAR, at(2026, 6, 15))
        assertEquals(at(2026, 1, 1, 0), r.startMs)
        assertEquals(at(2027, 1, 1, 0), r.endMs)
        assertEquals(at(2025, 1, 1, 0), r.prevStartMs)
        assertEquals(at(2026, 1, 1, 0), r.prevEndMs)
        assertEquals(12000L, r.spentPaise)
        assertEquals(2, r.count)
    }

    @Test fun emptyPeriodZerosAndNullPct() {
        val r = PeriodReviews.computePeriodReview(emptyList(), PeriodKind.MONTH, at(2026, 11, 15))
        assertEquals(0L, r.spentPaise)
        assertEquals(0L, r.incomePaise)
        assertEquals(0, r.count)
        assertNull(r.spentDeltaPct)
        assertTrue(r.entries.isEmpty())
    }

    @Test fun prevSpentZeroPctNull() {
        val r = PeriodReviews.computePeriodReview(
            listOf(tx(1000, false, "Food", at(2026, 11, 3))), PeriodKind.MONTH, at(2026, 11, 15),
        )
        assertEquals(1000L, r.spentPaise)
        assertNull(r.spentDeltaPct)
    }

    @Test fun zeroNegativeAmountsExcluded() {
        // JS NaN-amount row excluded: unrepresentable in Long API.
        val txs = listOf(
            tx(2000, false, "Food", at(2026, 11, 6)),
            tx(3000, true, "Salary", at(2026, 11, 7)),
            tx(-5000, false, "Food", at(2026, 11, 5)),
            tx(0, false, "Food", at(2026, 11, 5)),
            tx(-5000, true, "Salary", at(2026, 11, 5)),
            tx(0, true, "Salary", at(2026, 11, 5)),
            tx(-5000, false, "Food", at(2026, 10, 5)),
        )
        val r = PeriodReviews.computePeriodReview(txs, PeriodKind.MONTH, at(2026, 11, 15))
        assertEquals(2000L, r.spentPaise)
        assertEquals(3000L, r.incomePaise)
        assertEquals(2, r.count)
        assertNull(r.spentDeltaPct)
        assertEquals(listOf(PeriodReviewEntry("Food", 2000, 2000)), r.entries)
    }

    @Test fun transferPaymentMethodExcluded() {
        val txs = listOf(
            tx(2000, false, "Food", at(2026, 11, 6)),
            tx(3000, true, "Salary", at(2026, 11, 7)),
            tx(9999, false, "Food", at(2026, 11, 5), paymentMethod = "TRANSFER"),
            tx(9999, true, "Salary", at(2026, 11, 5), paymentMethod = "TRANSFER"),
            tx(8888, false, "Food", at(2026, 10, 5), paymentMethod = "TRANSFER"),
        )
        val r = PeriodReviews.computePeriodReview(txs, PeriodKind.MONTH, at(2026, 11, 15))
        assertEquals(2000L, r.spentPaise)
        assertEquals(3000L, r.incomePaise)
        assertEquals(2, r.count)
        assertNull(r.spentDeltaPct)
        assertEquals(listOf(PeriodReviewEntry("Food", 2000, 2000)), r.entries)
    }

    @Test fun transferCategoryAndDeletedExcluded() {
        val txs = listOf(
            tx(10000, false, "Transfer", at(2026, 11, 5)),
            tx(10000, true, "Transfer", at(2026, 11, 5)),
            tx(5000, false, "Food", at(2026, 11, 5), isDeleted = true),
            tx(5000, true, "Salary", at(2026, 11, 5), isDeleted = true),
            tx(2000, false, "Food", at(2026, 11, 6)),
            tx(3000, true, "Salary", at(2026, 11, 7)),
            tx(9000, false, "Food", at(2026, 10, 6), isDeleted = true),
        )
        val r = PeriodReviews.computePeriodReview(txs, PeriodKind.MONTH, at(2026, 11, 15))
        assertEquals(2000L, r.spentPaise)
        assertEquals(3000L, r.incomePaise)
        assertEquals(2, r.count)
        assertNull(r.spentDeltaPct)
        assertEquals(listOf(PeriodReviewEntry("Food", 2000, 2000)), r.entries)
    }

    @Test fun sumsSaturateInsteadOfWrapping() {
        val huge = Long.MAX_VALUE / 2
        val txs = listOf(
            tx(huge, false, "Food", at(2026, 11, 5)),
            tx(huge, false, "Food", at(2026, 11, 6)),
            tx(huge, false, "Food", at(2026, 11, 7)),
        )
        val r = PeriodReviews.computePeriodReview(txs, PeriodKind.MONTH, at(2026, 11, 15))
        assertEquals(Long.MAX_VALUE, r.spentPaise)
        assertEquals(Long.MAX_VALUE, r.entries.single().spentPaise)
        assertEquals(Long.MAX_VALUE, r.entries.single().deltaPaise)
    }
}
