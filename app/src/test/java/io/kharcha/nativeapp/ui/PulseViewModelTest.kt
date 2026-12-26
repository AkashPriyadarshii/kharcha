package io.kharcha.nativeapp.ui

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * State the Pulse ViewModel owns.
 *
 * [PulseViewModel] itself cannot be constructed in a JVM unit test: its init
 * launches on `viewModelScope` (`Dispatchers.Main`), which has no
 * implementation here, and `kotlinx-coroutines-test` is not a test dependency,
 * so there is no `Dispatchers.setMain`. Its `SettingsStore` is also a concrete
 * `Context`-bound class, not an interface. What is testable is the state it
 * hands to the screen: the derived flags and the metric mapping applied to
 * every repository snapshot.
 */
class PulseViewModelTest {

    // Same zone the production mapping reads, built from local time so the
    // calendar assertions do not depend on the machine's timezone.
    private val zone: ZoneId = ZoneId.systemDefault()

    private fun localMs(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDateTime.of(year, month, day, hour, 0).atZone(zone).toInstant().toEpochMilli()

    // ---- derived state ----

    @Test
    fun defaultStateIsLoadingWithNoLimitAndNoSnapshot() {
        val state = PulseUiState()
        assertTrue(state.isLoading)
        assertFalse(state.hasLimit)
        assertFalse(state.hasSnapshot)
        assertNull(state.monthSpendPaise)
        assertEquals(0, state.transactionCount)
        assertEquals(0, state.needsReviewCount)
        assertNull(state.error)
    }

    @Test
    fun hasLimitRequiresAPositiveLimit() {
        assertFalse(PulseUiState(monthlyLimitPaise = 0L).hasLimit)
        assertTrue(PulseUiState(monthlyLimitPaise = 1L).hasLimit)
    }

    @Test
    fun hasSnapshotNeedsBothLimitAndSpend() {
        // Spend is null until the first snapshot lands: never flash a snapshot.
        assertFalse(PulseUiState(monthlyLimitPaise = 3_000_000L, monthSpendPaise = null).hasSnapshot)
        // A zero limit means "not set on this device" even if spend is known.
        assertFalse(PulseUiState(monthlyLimitPaise = 0L, monthSpendPaise = 0L).hasSnapshot)
        // A real zero spend is still a snapshot.
        assertTrue(PulseUiState(monthlyLimitPaise = 3_000_000L, monthSpendPaise = 0L).hasSnapshot)
    }

    // ---- pulseBudgetMetrics ----

    @Test
    fun metricsUnderLimitDeriveRemainingPercentPaceAndDailySafe() {
        val state = pulseBudgetMetrics(
            spendPaise = 1_000_000L,
            monthlyLimitPaise = 3_000_000L,
            nowMs = localMs(2026, 1, 10),
        )
        assertEquals(3_000_000L, state.monthlyLimitPaise)
        assertEquals(1_000_000L, state.monthSpendPaise)
        assertEquals(2_000_000L, state.remainingPaise)
        assertEquals(33, state.spentPct) // 33.33% -> half-up 33
        assertEquals(22, state.daysLeft) // 31 - 10 + 1, today included
        assertEquals(0, state.daysOver) // 10.33 days of pace, truncated to 10 - 10
        assertEquals(90_909L, state.dailySafePaise) // 2,000,000 / 22 floored
        assertTrue(state.hasSnapshot)
    }

    @Test
    fun metricsOverLimitGoNegativeAndClampTheBar() {
        val state = pulseBudgetMetrics(
            spendPaise = 4_000_000L,
            monthlyLimitPaise = 3_000_000L,
            nowMs = localMs(2026, 1, 10),
        )
        assertEquals(-1_000_000L, state.remainingPaise)
        assertEquals(100, state.spentPct) // 133% clamped to the 0..100 bar
        assertEquals(31, state.daysOver) // 41.33 -> 41 - 10
        assertEquals(0L, state.dailySafePaise) // never negative
    }

    @Test
    fun metricsAtEvenPaceReportZeroDaysOver() {
        // 10 days of a 31-day month spent exactly 10/31 of the limit.
        val state = pulseBudgetMetrics(
            spendPaise = 1_000_000L,
            monthlyLimitPaise = 3_100_000L,
            nowMs = localMs(2026, 1, 10),
        )
        assertEquals(0, state.daysOver)
    }

    @Test
    fun metricsWithoutLimitStayHonestAboutSpend() {
        val now = localMs(2026, 1, 10)
        val noSpend = pulseBudgetMetrics(spendPaise = 0L, monthlyLimitPaise = 0L, nowMs = now)
        assertFalse(noSpend.hasLimit)
        assertFalse(noSpend.hasSnapshot)
        assertEquals(0, noSpend.spentPct)
        assertEquals(0, noSpend.daysOver)
        assertEquals(0L, noSpend.dailySafePaise)

        val withSpend = pulseBudgetMetrics(spendPaise = 500_000L, monthlyLimitPaise = 0L, nowMs = now)
        assertFalse(withSpend.hasLimit)
        assertFalse(withSpend.hasSnapshot)
        assertEquals(100, withSpend.spentPct) // no limit: any spend reads as 100%
        assertEquals(0, withSpend.daysOver)
        assertEquals(0L, withSpend.dailySafePaise)
        assertEquals(-500_000L, withSpend.remainingPaise)
    }

    @Test
    fun metricsRoundPercentHalfUpLikeJsMathRound() {
        val now = localMs(2026, 1, 10)
        assertEquals(13, pulseBudgetMetrics(1L, 8L, now).spentPct) // 12.5 -> 13
        assertEquals(1, pulseBudgetMetrics(1L, 200L, now).spentPct) // 0.5 -> 1
        assertEquals(100, pulseBudgetMetrics(199L, 200L, now).spentPct) // 99.5 -> 100
    }

    @Test
    fun metricsMonthEdgesKeepDaysLeftAtLeastOne() {
        // Last day of a 31-day month: only today is left, so daily safe keeps
        // the whole remainder instead of dividing by zero.
        val dec31 = pulseBudgetMetrics(
            spendPaise = 0L,
            monthlyLimitPaise = 3_000_000L,
            nowMs = localMs(2025, 12, 31),
        )
        assertEquals(1, dec31.daysLeft)
        assertEquals(3_000_000L, dec31.dailySafePaise)

        // First day of February: 28 days in 2026 (not a leap year), 29 in 2028.
        assertEquals(28, pulseBudgetMetrics(0L, 3_000_000L, localMs(2026, 2, 1)).daysLeft)
        assertEquals(29, pulseBudgetMetrics(0L, 3_000_000L, localMs(2028, 2, 1)).daysLeft)
    }

    @Test
    fun metricsNeverExceedTheDaysInTheMonth() {
        // Day 1 is the widest days-left value for each month length.
        val jan1 = pulseBudgetMetrics(0L, 3_000_000L, localMs(2026, 1, 1))
        assertEquals(31, jan1.daysLeft)
        val apr1 = pulseBudgetMetrics(0L, 3_000_000L, localMs(2026, 4, 1))
        assertEquals(30, apr1.daysLeft)
    }
}
