package io.kharcha.nativeapp.ui

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Boundaries for the balance-history helpers. Every test pins UTC so a local
 * day is a fixed 24h window and the arithmetic is DST-free by construction.
 */
class BalanceHistoryStateTest {

    private val zone = ZoneOffset.UTC
    private val nowMs: Long = ms(2026, 3, 15) // today is 2026-03-15

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0): Long =
        LocalDate.of(year, month, day)
            .atTime(hour, minute)
            .toInstant(zone)
            .toEpochMilli()

    private fun dayStart(year: Int, month: Int, day: Int): Long = ms(year, month, day)

    private fun tx(
        amountPaise: Long,
        isIncome: Boolean,
        timestampMs: Long,
    ) = BalanceHistoryTx(amountPaise = amountPaise, isIncome = isIncome, timestampMs = timestampMs)

    @Test
    fun bucketsOnePerDayAcrossTheRange() {
        val history = balanceHistoryOf(
            txs = listOf(
                tx(1_000, isIncome = true, timestampMs = ms(2026, 3, 15, 12)),
                tx(500, isIncome = false, timestampMs = ms(2026, 2, 14)),
                tx(9_999, isIncome = true, timestampMs = ms(2026, 2, 13, 23, 59)), // before range
                tx(9_999, isIncome = true, timestampMs = ms(2026, 3, 16)), // tomorrow
            ),
            rangeDays = 30,
            nowMs = nowMs,
            zone = zone,
        )
        assertEquals(30, history.buckets.size)
        assertEquals(dayStart(2026, 2, 14), history.buckets.first().dayStartMs)
        assertEquals(dayStart(2026, 3, 15), history.buckets.last().dayStartMs)
        assertTrue(history.hasTransactions)
    }

    @Test
    fun runningBalanceAccumulatesAcrossDays() {
        val history = balanceHistoryOf(
            txs = listOf(
                tx(10_000, isIncome = true, timestampMs = ms(2026, 2, 14, 9)),
                tx(3_000, isIncome = false, timestampMs = ms(2026, 2, 15, 9)),
                tx(500, isIncome = true, timestampMs = ms(2026, 3, 15, 9)),
            ),
            rangeDays = 30,
            nowMs = nowMs,
            zone = zone,
        )
        assertEquals(10_000L, history.buckets[0].balancePaise)
        assertEquals(7_000L, history.buckets[1].balancePaise)
        assertEquals(7_000L, history.buckets[14].balancePaise) // flat days carry the balance
        assertEquals(7_500L, history.buckets[29].balancePaise)
        assertEquals(7_500L, history.totalPaise)
    }

    @Test
    fun rangeSlicingIncludesStartAndExcludesTomorrow() {
        val history = balanceHistoryOf(
            txs = listOf(
                tx(100, isIncome = true, timestampMs = dayStart(2026, 2, 14)), // exact start
                tx(200, isIncome = true, timestampMs = ms(2026, 3, 15, 23, 59)), // last minute
                tx(400, isIncome = true, timestampMs = dayStart(2026, 3, 16)), // exact end
            ),
            rangeDays = 30,
            nowMs = nowMs,
            zone = zone,
        )
        assertEquals(300L, history.totalPaise)
        assertEquals(100L, history.buckets.first().netPaise)
        assertEquals(200L, history.buckets.last().netPaise)
    }

    @Test
    fun biggestUpAndDownDaysPickLargestMovement() {
        val history = balanceHistoryOf(
            txs = listOf(
                tx(5_000, isIncome = true, timestampMs = ms(2026, 3, 1)),
                tx(10_000, isIncome = true, timestampMs = ms(2026, 3, 2)),
                tx(7_000, isIncome = false, timestampMs = ms(2026, 3, 3)),
                tx(2_000, isIncome = false, timestampMs = ms(2026, 3, 4)),
            ),
            rangeDays = 30,
            nowMs = nowMs,
            zone = zone,
        )
        assertEquals(dayStart(2026, 3, 2), history.biggestUp?.dayStartMs)
        assertEquals(10_000L, history.biggestUp?.netPaise)
        assertEquals(dayStart(2026, 3, 3), history.biggestDown?.dayStartMs)
        assertEquals(-7_000L, history.biggestDown?.netPaise)
    }

    @Test
    fun biggestMovementTieKeepsEarlierDay() {
        val history = balanceHistoryOf(
            txs = listOf(
                tx(5_000, isIncome = true, timestampMs = ms(2026, 3, 1)),
                tx(5_000, isIncome = true, timestampMs = ms(2026, 3, 2)),
            ),
            rangeDays = 30,
            nowMs = nowMs,
            zone = zone,
        )
        assertEquals(dayStart(2026, 3, 1), history.biggestUp?.dayStartMs)
        assertNull(history.biggestDown)
    }

    @Test
    fun emptyRangeHasNoTransactionsAndZeroTotal() {
        val history = balanceHistoryOf(emptyList(), rangeDays = 90, nowMs = nowMs, zone = zone)
        assertEquals(90, history.buckets.size)
        assertEquals(0L, history.totalPaise)
        assertFalse(history.hasTransactions)
        assertNull(history.biggestUp)
        assertNull(history.biggestDown)
        assertTrue(history.buckets.all { it.balancePaise == 0L })
    }

    @Test
    fun singleDayRangeOnlyCountsToday() {
        val history = balanceHistoryOf(
            txs = listOf(
                tx(2_000, isIncome = true, timestampMs = ms(2026, 3, 15, 8)),
                tx(9_999, isIncome = true, timestampMs = ms(2026, 3, 14, 23, 59)),
            ),
            rangeDays = 1,
            nowMs = nowMs,
            zone = zone,
        )
        assertEquals(1, history.buckets.size)
        assertEquals(dayStart(2026, 3, 15), history.buckets.single().dayStartMs)
        assertEquals(2_000L, history.buckets.single().balancePaise)
        assertEquals(2_000L, history.totalPaise)
    }

    @Test
    fun nonPositiveRangeStillYieldsOneDay() {
        val history = balanceHistoryOf(
            txs = listOf(tx(700, isIncome = true, timestampMs = ms(2026, 3, 15))),
            rangeDays = 0,
            nowMs = nowMs,
            zone = zone,
        )
        assertEquals(1, history.rangeDays)
        assertEquals(700L, history.totalPaise)
    }

    @Test
    fun zeroNetDayStillAdvancesTheLine() {
        val history = balanceHistoryOf(
            txs = listOf(
                tx(500, isIncome = true, timestampMs = ms(2026, 3, 15, 9)),
                tx(500, isIncome = false, timestampMs = ms(2026, 3, 15, 10)),
            ),
            rangeDays = 2,
            nowMs = nowMs,
            zone = zone,
        )
        assertEquals(0L, history.buckets[0].balancePaise)
        assertEquals(0L, history.buckets[1].netPaise)
        assertEquals(0L, history.buckets[1].balancePaise)
        assertEquals(0L, history.totalPaise)
        assertTrue(history.hasTransactions)
    }

    @Test
    fun incomeIsPositiveAndExpenseNegative() {
        assertEquals(1_200L, signedBalancePaise(tx(1_200, isIncome = true, timestampMs = 0)))
        assertEquals(-1_200L, signedBalancePaise(tx(1_200, isIncome = false, timestampMs = 0)))
    }

    @Test
    fun expenseSignSaturatesAtLongMin() {
        // -Long.MIN_VALUE is +2^63, which only fits saturated at Long.MAX_VALUE.
        assertEquals(Long.MAX_VALUE, signedBalancePaise(tx(Long.MIN_VALUE, isIncome = false, timestampMs = 0)))
    }

    @Test
    fun dayNetAndRunningBalanceSaturateInsteadOfWrapping() {
        val history = balanceHistoryOf(
            txs = listOf(
                tx(Long.MAX_VALUE, isIncome = true, timestampMs = ms(2026, 3, 14, 9)),
                tx(1, isIncome = true, timestampMs = ms(2026, 3, 14, 10)),
                tx(1, isIncome = true, timestampMs = ms(2026, 3, 15, 9)),
            ),
            rangeDays = 30,
            nowMs = nowMs,
            zone = zone,
        )
        // 30 days ending 2026-03-15 start on 2026-02-14: Mar 14 is index 28, Mar 15 index 29.
        assertEquals(Long.MAX_VALUE, history.buckets[28].netPaise)
        assertEquals(Long.MAX_VALUE, history.buckets[28].balancePaise)
        assertEquals(Long.MAX_VALUE, history.buckets[29].balancePaise)
        assertEquals(Long.MAX_VALUE, history.totalPaise)
    }

    @Test
    fun dayLabelIsEnglishAndOptionalYear() {
        val day = dayStart(2026, 12, 22)
        assertEquals("22 Dec", balanceDayLabel(day, zone = zone))
        assertEquals("22 Dec 2026", balanceDayLabel(day, includeYear = true, zone = zone))
    }

    // ---- Scrub ----

    @Test
    fun scrubIndexClampsAndRoundsToNearestPoint() {
        assertEquals(0, scrubIndex(-40f, 0f, 300f, 4))
        assertEquals(0, scrubIndex(0f, 0f, 300f, 4))
        assertEquals(1, scrubIndex(60f, 0f, 300f, 4)) // step 100 -> 0.6 rounds up
        assertEquals(1, scrubIndex(140f, 0f, 300f, 4)) // 1.4 rounds down
        assertEquals(2, scrubIndex(160f, 0f, 300f, 4)) // 1.6 rounds up
        assertEquals(3, scrubIndex(300f, 0f, 300f, 4))
        assertEquals(3, scrubIndex(999f, 0f, 300f, 4))
    }

    @Test
    fun scrubIndexHonoursPlotLeftAndZeroWidth() {
        assertEquals(0, scrubIndex(30f, 40f, 300f, 4)) // left of the plot -> first
        assertEquals(1, scrubIndex(140f, 40f, 300f, 4)) // (140-40)/100 = 1
        assertEquals(3, scrubIndex(400f, 40f, 300f, 4))
        assertEquals(0, scrubIndex(10f, 0f, 0f, 5))
    }

    @Test
    fun scrubIndexHandlesSingleAndEmptyCounts() {
        assertEquals(0, scrubIndex(10f, 0f, 100f, 1))
        assertEquals(-1, scrubIndex(10f, 0f, 100f, 0))
        assertEquals(-1, scrubIndex(10f, 0f, 100f, -2))
    }

    @Test
    fun scrubLabelReadsTheBucketAndMasks() {
        val buckets = listOf(
            BalanceDayBucket(dayStart(2026, 12, 21), netPaise = 100, balancePaise = 1_234_00L),
            BalanceDayBucket(dayStart(2026, 12, 22), netPaise = -50, balancePaise = -500L),
        )
        assertEquals("21 Dec · ₹1,234", scrubLabel(0, buckets, zone = zone))
        assertEquals("22 Dec 2026 · -₹5", scrubLabel(1, buckets, includeYear = true, zone = zone))
        assertEquals("21 Dec · •••••", scrubLabel(0, buckets, stealth = true, zone = zone))
        assertNull(scrubLabel(-1, buckets, zone = zone))
        assertNull(scrubLabel(2, buckets, zone = zone))
        assertNull(scrubLabel(0, emptyList(), zone = zone))
    }
}
