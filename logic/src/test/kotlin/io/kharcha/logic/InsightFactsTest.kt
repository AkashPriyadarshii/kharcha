package io.kharcha.logic

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightFactsTest {
    private fun localMs(y: Int, m: Int, d: Int, h: Int = 12): Long =
        LocalDateTime.of(y, m, d, h, 0, 0)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    @Test
    fun `detectCategorySpikes flags material 1_5x spike and excludes Other and thin history`() {
        val now = localMs(2026, 4, 20)
        val txs = listOf(
            // Prior 2 months Food = 1000 each, Other = 1000 each (mean total = 2000)
            InsightTxLike(amountPaise = 1000L, isIncome = false, category = "Food", timestampMs = localMs(2026, 3, 10)),
            InsightTxLike(amountPaise = 1000L, isIncome = false, category = "Other", timestampMs = localMs(2026, 3, 11)),
            InsightTxLike(amountPaise = 1000L, isIncome = false, category = "Food", timestampMs = localMs(2026, 2, 10)),
            InsightTxLike(amountPaise = 1000L, isIncome = false, category = "Other", timestampMs = localMs(2026, 2, 11)),
            // Current month Food = 2000 (2x usual, excess 1000 >= 5% of 2000)
            InsightTxLike(amountPaise = 2000L, isIncome = false, category = "Food", timestampMs = localMs(2026, 4, 5)),
            // Other must never be flagged
            InsightTxLike(amountPaise = 5000L, isIncome = false, category = "Other", timestampMs = localMs(2026, 4, 5)),
            // Thin history category
            InsightTxLike(amountPaise = 100L, isIncome = false, category = "Travel", timestampMs = localMs(2026, 3, 5)),
            InsightTxLike(amountPaise = 9000L, isIncome = false, category = "Travel", timestampMs = localMs(2026, 4, 5)),
        )
        val spikes = InsightFacts.detectCategorySpikes(txs, now)
        assertEquals(listOf(CategorySpike("Food", 2000L, 1000L, 1000L, 100L)), spikes)
    }

    @Test
    fun `detectLargeTransactions flags gt 3x median and respects excludeMerchants`() {
        val now = localMs(2026, 4, 20)
        val txs = listOf(
            InsightTxLike(id = "1", merchant = "Cafe", amountPaise = 1000L, isIncome = false, category = "Food", timestampMs = localMs(2026, 4, 1)),
            InsightTxLike(id = "2", merchant = "Cafe", amountPaise = 1000L, isIncome = false, category = "Food", timestampMs = localMs(2026, 4, 2)),
            InsightTxLike(id = "3", merchant = "Cafe", amountPaise = 1000L, isIncome = false, category = "Food", timestampMs = localMs(2026, 4, 3)),
            InsightTxLike(id = "4", merchant = "Cafe", amountPaise = 1000L, isIncome = false, category = "Food", timestampMs = localMs(2026, 4, 4)),
            InsightTxLike(id = "5", merchant = "Feast", amountPaise = 4000L, isIncome = false, category = "Food", timestampMs = localMs(2026, 4, 5)),
        )
        val flags = InsightFacts.detectLargeTransactions(txs, now)
        assertEquals(listOf(LargeTransactionFlag("5", "Feast", "Food", 4000L, 1000L, 4L)), flags)

        val excluded = InsightFacts.detectLargeTransactions(
            txs,
            now,
            LargeTransactionOptions(currentMonthOnly = true, excludeMerchants = setOf("  feast ")),
        )
        assertTrue(excluded.isEmpty())
    }

    @Test
    fun `detectMerchantOutliers MAD zero fallback and excess floor`() {
        val now = localMs(2026, 4, 20)
        val baseline = (1..8).map {
            InsightTxLike(id = "b$it", merchant = "Swiggy", amountPaise = 10_000L, isIncome = false, category = "Food", timestampMs = localMs(2026, 4, it))
        }
        val big = InsightTxLike(id = "x", merchant = "Swiggy", amountPaise = 70_000L, isIncome = false, category = "Food", timestampMs = localMs(2026, 4, 10))
        val flags = InsightFacts.detectMerchantOutliers(baseline + big, now)
        assertEquals(1, flags.size)
        assertEquals("x", flags[0].txId)
        assertEquals(null, flags[0].modifiedZ)
        assertEquals(60_000L, flags[0].excessPaise)
        assertEquals(7L, flags[0].multiple)
    }

    @Test
    fun `detectBillsDueFacts returns active not-ended bills in 3 day window`() {
        val now = localMs(2026, 4, 10, 12)
        val dueIn2d = localMs(2026, 4, 12, 12)
        val dueIn5d = localMs(2026, 4, 15, 12)
        val bills = listOf(
            TrackedBillLike("b1", "Internet", 99900L, BillCadence.MONTHLY, dueIn2d, null, 0, null, true),
            TrackedBillLike("b2", "Later", 50000L, BillCadence.MONTHLY, dueIn5d, null, 0, null, true),
            TrackedBillLike("b3", "Ended", 50000L, BillCadence.MONTHLY, dueIn2d, null, 1, 1, true),
        )
        val facts = InsightFacts.detectBillsDueFacts(bills, now)
        assertEquals(listOf(BillDueFact("b1", "Internet", 99900L, dueIn2d)), facts)
    }

    @Test
    fun `detectCardUseFacts flags at or above 80 percent utilization`() {
        val facts = InsightFacts.detectCardUseFacts(
            listOf(
                CardUseInput("c1", "HDFC", "1234", 100_000L, -80_000L),
                CardUseInput("c2", "ICICI", "9999", 100_000L, -79_999L),
                CardUseInput("c3", "Axis", "", 100_000L, 50_000L),
            ),
        )
        assertEquals(listOf(CardUseFact("c1", "HDFC ••1234", 80L, 80_000L, 100_000L)), facts)
    }
}
