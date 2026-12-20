package io.kharcha.logic

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 1:1 port of `src/utils/forecast.test.mjs` (6 JS tests -> 6 @Test).
 *
 * Excluded JS cases: none - every one of the 6 tests uses representable
 * inputs and is ported with its assertions unchanged.
 *
 * Divergence ledger (not exercised by the JS suite):
 *  - JS `new Date(nowMs)` is Invalid outside +/-8.64e15 ms, which yields NaN
 *    for elapsedDays/daysInMonth/daysLeftInclToday. Int fields cannot hold
 *    NaN, so [Forecast.computeMonthForecast] returns 0 for those three (with
 *    spent 0 and all projections null, matching JS's non-NaN fields).
 *  - Fractional/NaN/Infinity numbers and `undefined` fields are forbidden by
 *    the typed API (Long/Boolean/defaults); `paymentMethod: null` maps to
 *    Kotlin `null` and `isDeleted: undefined` to the default `false`.
 */
class ForecastTest {
    private fun d(y: Int, m: Int, day: Int): Long = // m is 0-based, like JS Date
        LocalDateTime.of(y, m + 1, day, 12, 0, 0)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    private fun exp(ms: Long, paise: Long): ForecastTxLike =
        ForecastTxLike(amountPaise = paise, isIncome = false, category = "Food", timestampMs = ms)

    private fun inc(ms: Long, paise: Long): ForecastTxLike =
        ForecastTxLike(amountPaise = paise, isIncome = true, category = "Income", timestampMs = ms)

    @Test
    fun `forecast projected and usual from prior 3 complete months`() {
        val now = d(2026, 3, 15) // Apr 15, 30-day month, elapsed 15
        val txs = listOf(
            exp(d(2026, 3, 2), 15000), // current month spent 15000
            exp(d(2026, 2, 5), 20000), // Mar
            exp(d(2026, 1, 5), 21000), // Feb
            exp(d(2026, 0, 5), 19000), // Jan
            inc(d(2026, 3, 1), 999999), // income ignored
            exp(d(2026, 4, 1), 7777), // future ignored
            exp(d(2026, 3, 3), 5555).copy(category = "Transfer"), // transfer ignored
            exp(d(2026, 3, 4), 4444).copy(isDeleted = true), // deleted ignored
        )
        val f = Forecast.computeMonthForecast(txs, now)
        assertEquals(15000L, f.spentPaise)
        assertEquals(30000L, f.projectedPaise) // 15000*30/15
        assertEquals(20000L, f.usualPaise)
        assertEquals(10000L, f.overUsualPaise)
        assertEquals(Math.floor((20000.0 - 15000.0) / 16).toLong(), f.dailyToStayAtUsualPaise)
        assertEquals(15, f.elapsedDays)
        assertEquals(16, f.daysLeftInclToday)
    }

    @Test
    fun `forecast TRANSFER paymentMethod excluded even when category is Other (legacy rows)`() {
        val now = d(2026, 3, 15)
        val txs = listOf(
            exp(d(2026, 3, 2), 15000),
            exp(d(2026, 3, 3), 7000).copy(category = "Other", paymentMethod = "TRANSFER"),
            exp(d(2026, 3, 4), 8000).copy(category = "Other", paymentMethod = "TRANSFER", isIncome = true),
            exp(d(2026, 2, 5), 9000),
            exp(d(2026, 2, 6), 4000).copy(category = "Other", paymentMethod = "TRANSFER"),
        )
        val f = Forecast.computeMonthForecast(txs, now)
        assertEquals(15000L, f.spentPaise)
    }

    @Test
    fun `forecast suppressed before day 7, usual null when a prior month is empty`() {
        val now = d(2026, 3, 3)
        val txs = listOf(exp(d(2026, 3, 1), 5000), exp(d(2026, 2, 2), 9000))
        val f = Forecast.computeMonthForecast(txs, now)
        assertNull(f.projectedPaise)
        assertNull(f.usualPaise)
        assertNull(f.overUsualPaise)
        assertNull(f.dailyToStayAtUsualPaise)
    }

    @Test
    fun `forecast under usual gives no overage lines`() {
        val now = d(2026, 3, 20)
        val txs = listOf(
            exp(d(2026, 3, 2), 6000),
            exp(d(2026, 2, 2), 30000),
            exp(d(2026, 1, 2), 30000),
            exp(d(2026, 0, 2), 30000),
        )
        val f = Forecast.computeMonthForecast(txs, now)
        assertEquals(9000L, f.projectedPaise) // 6000*30/20
        assertEquals(30000L, f.usualPaise)
        assertNull(f.overUsualPaise)
        assertNull(f.dailyToStayAtUsualPaise)
    }

    @Test
    fun `forecast empty current month (0 counted rows) gives null projected, not 0`() {
        val now = d(2026, 3, 15) // day >= 7, so the day gate alone would project 0
        val f = Forecast.computeMonthForecast(emptyList(), now)
        assertEquals(0L, f.spentPaise)
        assertNull(f.projectedPaise)
        assertNull(f.overUsualPaise)
    }

    @Test
    fun `forecast single current-month tx still projects`() {
        val now = d(2026, 3, 15)
        val f = Forecast.computeMonthForecast(listOf(exp(d(2026, 3, 2), 15000)), now)
        assertEquals(15000L, f.spentPaise)
        assertEquals(30000L, f.projectedPaise) // 15000*30/15
    }

    // Held-out cases (not in forecast.test.mjs): mutation-blind boundaries with
    // goldens recorded from the JS oracle. `daysLeftInclToday > 0` has no case:
    // for any valid date it is at least 1, so the branch is unreachable.

    @Test
    fun `held-out day 7 boundary projects, day 6 suppresses`() {
        val priors = listOf(exp(d(2026, 4, 2), 9000), exp(d(2026, 3, 2), 9000), exp(d(2026, 2, 2), 9000))
        val txs = listOf(exp(d(2026, 5, 2), 7000)) + priors

        val day7 = Forecast.computeMonthForecast(txs, d(2026, 5, 7))
        assertEquals(7000L, day7.spentPaise)
        assertEquals(30000L, day7.projectedPaise) // 7000*30/7
        assertEquals(9000L, day7.usualPaise)
        assertEquals(21000L, day7.overUsualPaise)
        assertEquals(83L, day7.dailyToStayAtUsualPaise) // floor((9000 - 7000) / 24)
        assertEquals(7, day7.elapsedDays)
        assertEquals(30, day7.daysInMonth)
        assertEquals(24, day7.daysLeftInclToday)

        val day6 = Forecast.computeMonthForecast(txs, d(2026, 5, 6))
        assertEquals(7000L, day6.spentPaise)
        assertNull(day6.projectedPaise)
        assertEquals(9000L, day6.usualPaise)
        assertNull(day6.overUsualPaise)
        assertNull(day6.dailyToStayAtUsualPaise)
        assertEquals(6, day6.elapsedDays)
        assertEquals(25, day6.daysLeftInclToday)
    }

    @Test
    fun `held-out over usual but spent not below usual gives no daily line`() {
        val now = d(2026, 3, 10)
        val txs = listOf(
            exp(d(2026, 3, 2), 50000),
            exp(d(2026, 2, 2), 10000),
            exp(d(2026, 1, 2), 10000),
            exp(d(2026, 0, 2), 10000),
        )
        val f = Forecast.computeMonthForecast(txs, now)
        assertEquals(50000L, f.spentPaise)
        assertEquals(150000L, f.projectedPaise) // 50000*30/10
        assertEquals(10000L, f.usualPaise)
        assertEquals(140000L, f.overUsualPaise)
        assertNull(f.dailyToStayAtUsualPaise) // spentPaise >= usualPaise
        assertEquals(21, f.daysLeftInclToday)
    }

    @Test
    fun `held-out non-positive amounts are not counted`() {
        val txs = listOf(exp(d(2026, 3, 4), 0), exp(d(2026, 3, 5), -700), exp(d(2026, 3, 6), 800))
        val f = Forecast.computeMonthForecast(txs, d(2026, 3, 15))
        assertEquals(800L, f.spentPaise)
        assertEquals(1600L, f.projectedPaise) // 800*30/15
        assertNull(f.usualPaise)
    }

    @Test
    fun `held-out sum beyond Long range saturates instead of wrapping negative`() {
        // JS (double) returns the full positive sum; Long cannot hold it, so
        // the projection clamps at Long.MAX_VALUE rather than wrapping.
        val now = d(2026, 3, 15)
        val txs = listOf(exp(d(2026, 3, 2), Long.MAX_VALUE), exp(d(2026, 3, 3), Long.MAX_VALUE))
        val f = Forecast.computeMonthForecast(txs, now)
        assertEquals(Long.MAX_VALUE, f.spentPaise)
        assertEquals(Long.MAX_VALUE, f.projectedPaise)
        assertNull(f.usualPaise)
    }

    @Test
    fun `held-out timestamp equal to now is counted`() {
        val now = d(2026, 3, 15)
        val f = Forecast.computeMonthForecast(listOf(exp(now, 5000)), now)
        assertEquals(5000L, f.spentPaise) // timestampMs <= nowMs is inclusive
        assertEquals(10000L, f.projectedPaise) // 5000*30/15
    }
}
