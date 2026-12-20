package io.kharcha.logic

import java.util.Calendar
import org.junit.Test
import org.junit.Assert.assertEquals

class PulseMetricsTest {
    private fun localMs(year: Int, month0: Int, day: Int, hour: Int = 12): Long =
        Calendar.getInstance().apply {
            clear()
            set(year, month0, day, hour, 0, 0)
        }.timeInMillis

    @Test
    fun `normal budget calculation`() {
        val nowMs = localMs(2026, 3, 15, 12)
        val res = computePulseBudgetMetrics(10_000L, 30_000L, nowMs)
        assertEquals(20_000L, res.remaining)
        assertEquals(33, res.pct)
        assertEquals(16, res.daysLeft)
        assertEquals(50.0, res.pacePct, 0.0)
        assertEquals(Math.floorDiv(20_000L, 16L), res.dailySafe)
    }

    @Test
    fun `zero monthlyLimitPaise does not produce NaN`() {
        val nowMs = localMs(2026, 3, 15, 12)
        val resZeroSpend = computePulseBudgetMetrics(0L, 0L, nowMs)
        assertEquals(0, resZeroSpend.pct)
        assertEquals(0L, resZeroSpend.dailySafe)

        val resWithSpend = computePulseBudgetMetrics(5_000L, 0L, nowMs)
        assertEquals(100, resWithSpend.pct)
        assertEquals(-5_000L, resWithSpend.remaining)
        assertEquals(0L, resWithSpend.dailySafe)
    }

    @Test
    fun `overspent caps pct at 100 and dailySafe at 0`() {
        val nowMs = localMs(2026, 3, 30, 12)
        val res = computePulseBudgetMetrics(45_000L, 30_000L, nowMs)
        assertEquals(-15_000L, res.remaining)
        assertEquals(100, res.pct)
        assertEquals(1, res.daysLeft)
        assertEquals(100.0, res.pacePct, 0.0)
        assertEquals(0L, res.dailySafe)
    }

    @Test
    fun `today-vs-tomorrow safe-to-spend with spentTodayPaise`() {
        val nowMs = localMs(2026, 3, 15, 12)
        val res = computePulseBudgetMetrics(10_500L, 30_000L, nowMs, 500L)
        assertEquals(500L, res.spentTodayPaise)
        assertEquals(1250L - 500L, res.todayRemainingPaise)
        assertEquals(Math.floorDiv(19_500L, 15L), res.tomorrowDailySafePaise)
    }

    @Test
    fun `todayRemainingPaise can go negative when overspent today`() {
        val nowMs = localMs(2026, 3, 15, 12)
        val res = computePulseBudgetMetrics(12_000L, 30_000L, nowMs, 2_000L)
        assertEquals(2_000L, res.spentTodayPaise)
        assertEquals(1250L - 2_000L, res.todayRemainingPaise)
        assertEquals(Math.floorDiv(18_000L, 15L), res.tomorrowDailySafePaise)
    }

    @Test
    fun `last day of month sets tomorrowDailySafePaise to 0`() {
        val nowMs = localMs(2026, 3, 30, 12)
        val res = computePulseBudgetMetrics(25_000L, 30_000L, nowMs, 1_000L)
        assertEquals(1, res.daysLeft)
        assertEquals(1_000L, res.spentTodayPaise)
        assertEquals(6_000L - 1_000L, res.todayRemainingPaise)
        assertEquals(0L, res.tomorrowDailySafePaise)
    }

    @Test
    fun `backwards compatible defaults when spentTodayPaise omitted`() {
        val nowMs = localMs(2026, 3, 15, 12)
        val res = computePulseBudgetMetrics(10_000L, 30_000L, nowMs)
        assertEquals(0L, res.spentTodayPaise)
        assertEquals(res.dailySafe, res.todayRemainingPaise)
        assertEquals(Math.floorDiv(20_000L, 15L), res.tomorrowDailySafePaise)
    }

    @Test
    fun `daysOver over pace positive, under pace negative, fraction truncated, no budget 0`() {
        val nowMs = localMs(2026, 3, 15, 12)
        assertEquals(5, computePulseBudgetMetrics(20_000L, 30_000L, nowMs).daysOver)
        assertEquals(-5, computePulseBudgetMetrics(10_000L, 30_000L, nowMs).daysOver)
        assertEquals(0, computePulseBudgetMetrics(15_500L, 30_000L, nowMs).daysOver)
        assertEquals(-5, computePulseBudgetMetrics(9_500L, 30_000L, nowMs).daysOver)
        assertEquals(0, computePulseBudgetMetrics(5_000L, 0L, nowMs).daysOver)
    }

    @Test
    fun `clamps negative spentTodayPaise and negative spendPaise`() {
        val nowMs = localMs(2026, 3, 15, 12)
        val negToday = computePulseBudgetMetrics(10_000L, 30_000L, nowMs, -500L)
        assertEquals(0L, negToday.spentTodayPaise)
        assertEquals(negToday.dailySafe, negToday.todayRemainingPaise)

        val negSpend = computePulseBudgetMetrics(-1_000L, 30_000L, nowMs)
        assertEquals(0, negSpend.pct)
        assertEquals(31_000L, negSpend.remaining)
    }
}
