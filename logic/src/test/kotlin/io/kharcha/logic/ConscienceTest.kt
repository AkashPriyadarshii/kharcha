package io.kharcha.logic

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConscienceTest {
    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0, sec: Int = 0, ms: Int = 0): Long =
        LocalDateTime.of(y, m + 1, d, h, min, sec, ms * 1_000_000)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    private fun tx(
        timestampMs: Long,
        paise: Long,
        category: String = "Food",
        paymentMethod: String? = null,
        merchant: String? = "Shop",
        isIncome: Boolean = false,
        isDeleted: Boolean = false,
    ): ConscienceTxLike = ConscienceTxLike(
        amountPaise = paise,
        isIncome = isIncome,
        category = category,
        paymentMethod = paymentMethod,
        merchant = merchant,
        isDeleted = isDeleted,
        timestampMs = timestampMs,
    )

    private val MAX = JsCompat.MAX_SAFE_LONG

    private fun burstOpts(minCount: Long, windowMs: Long) = SpendingBurstOptions(minCount, windowMs)

    // ---------- detectSpendingBurst ----------

    @Test
    fun burstFiresAboveMinCountWithWindowBoundsAndTotal() {
        val t0 = at(2026, 3, 15, 9)
        val txs = listOf(
            tx(t0, 1000),
            tx(t0 + 10 * 60_000, 2000),
            tx(t0 + 20 * 60_000, 3000),
            tx(at(2026, 3, 14, 9), 9999), // earlier singleton
        )
        val out = Conscience.detectSpendingBurst(txs, at(2026, 3, 15, 12), burstOpts(3, 3_600_000))
        assertEquals(
            SpendingBurst(count = 3, windowStartMs = t0, windowEndMs = t0 + 3_600_000, totalPaise = 6000),
            out,
        )
    }

    @Test
    fun burstBelowMinCountReturnsNullSpacingBeyondWindowDoesNotPair() {
        val t0 = at(2026, 3, 15, 9)
        val txs = listOf(tx(t0, 1000), tx(t0 + 3_600_001, 1000)) // 1ms past a 1h window
        assertNull(Conscience.detectSpendingBurst(txs, at(2026, 3, 15, 12), burstOpts(2, 3_600_000)))
        val single = listOf(tx(t0, 1000))
        assertNull(Conscience.detectSpendingBurst(single, at(2026, 3, 15, 12), burstOpts(2, 3_600_000)))
    }

    @Test
    fun burstWindowEndIsInclusiveTxsExactlyWindowMsApartBothCount() {
        val t0 = at(2026, 3, 15, 9)
        val txs = listOf(tx(t0, 1000), tx(t0 + 3_600_000, 2500))
        val out = Conscience.detectSpendingBurst(txs, at(2026, 3, 15, 12), burstOpts(2, 3_600_000))
        assertEquals(
            SpendingBurst(count = 2, windowStartMs = t0, windowEndMs = t0 + 3_600_000, totalPaise = 3500),
            out,
        )
    }

    @Test
    fun burstTieOnCountReturnsEarliestWindowLargerLaterClusterWins() {
        val a = at(2026, 3, 14, 9)
        val b = at(2026, 3, 15, 9)
        val tie = listOf(
            tx(a, 100), tx(a + 60_000, 100),
            tx(b, 900), tx(b + 60_000, 900),
        )
        val tieOut = Conscience.detectSpendingBurst(tie, at(2026, 3, 15, 12), burstOpts(2, 3_600_000))!!
        assertEquals(a, tieOut.windowStartMs)
        assertEquals(200L, tieOut.totalPaise)

        val bigger = tie + tx(b + 120_000, 900)
        val bigOut = Conscience.detectSpendingBurst(bigger, at(2026, 3, 15, 12), burstOpts(2, 3_600_000))!!
        assertEquals(b, bigOut.windowStartMs)
        assertEquals(3, bigOut.count)
        assertEquals(2700L, bigOut.totalPaise)
    }

    @Test
    fun burstUnsortedInputSortedTransferDeletedIncomeFutureZeroRowsExcluded() {
        val t0 = at(2026, 3, 15, 9)
        val txs = listOf(
            tx(t0 + 20 * 60_000, 3000),
            tx(t0, 1000),
            tx(t0 + 10 * 60_000, 2000),
            tx(t0 + 5 * 60_000, 77777, category = "Transfer"),
            tx(t0 + 6 * 60_000, 77777, paymentMethod = "TRANSFER"),
            tx(t0 + 7 * 60_000, 77777, isDeleted = true),
            tx(t0 + 8 * 60_000, 77777, isIncome = true),
            tx(t0 + 9 * 60_000, 0),
            // EXCLUDED: tx(t0 + 9 * 60_000, Number.NaN) - NaN amount unrepresentable as Kotlin Long.
            tx(at(2026, 3, 16, 9), 77777), // future vs nowMs
        )
        val out = Conscience.detectSpendingBurst(txs, at(2026, 3, 15, 12), burstOpts(3, 3_600_000))
        assertEquals(
            SpendingBurst(count = 3, windowStartMs = t0, windowEndMs = t0 + 3_600_000, totalPaise = 6000),
            out,
        )
    }

    @Test
    fun burstInvalidOptsReturnNull() {
        val t0 = at(2026, 3, 15, 9)
        val txs = listOf(tx(t0, 1000), tx(t0 + 1000, 1000))
        val now = at(2026, 3, 15, 12)
        // Representable sub-cases. EXCLUDED: minCount 2.5 / NaN and windowMs
        // NaN / Infinity - fractional/NaN/Infinity unrepresentable in the
        // Long options API (see Conscience KDoc).
        for (opts in listOf(
            burstOpts(1, 1000),
            burstOpts(0, 1000),
            burstOpts(2, 0),
            burstOpts(2, -5),
        )) {
            assertNull(Conscience.detectSpendingBurst(txs, now, opts))
        }
    }

    @Test
    fun burstWindowTotalOverflowingSafeIntegerReturnsNull() {
        val t0 = at(2026, 3, 15, 9)
        val txs = listOf(tx(t0, MAX), tx(t0 + 1000, 1))
        assertNull(Conscience.detectSpendingBurst(txs, at(2026, 3, 15, 12), burstOpts(2, 3_600_000)))
    }

    // ---------- detectLateNightSpend ----------

    @Test
    fun lateNight2300And0459Count0500And2259DoNotDefaults2305() {
        val now = at(2026, 3, 15, 12) // Apr 15 noon; lookback = Apr 14 noon+
        val txs = listOf(
            tx(at(2026, 3, 14, 23, 0), 1000),
            tx(at(2026, 3, 15, 4, 59), 2000),
            tx(at(2026, 3, 15, 5, 0), 77777),
            tx(at(2026, 3, 14, 22, 59), 77777),
        )
        assertEquals(
            LateNightSpend(count = 2, totalPaise = 3000, latestMs = at(2026, 3, 15, 4, 59)),
            Conscience.detectLateNightSpend(txs, now),
        )
    }

    @Test
    fun lateNightRenewalSubscriptionRechargeMerchantsAreExemptCaseInsensitive() {
        val now = at(2026, 3, 15, 12)
        val exempt = listOf(
            tx(at(2026, 3, 14, 23, 30), 5000, merchant = "Monthly Renewal"),
            tx(at(2026, 3, 15, 0, 30), 5000, merchant = "SUBSCRIPTION box"),
            tx(at(2026, 3, 15, 1, 30), 5000, merchant = "Prepaid recharge"),
        )
        assertNull(Conscience.detectLateNightSpend(exempt, now))
        val mixed = exempt + tx(at(2026, 3, 15, 2, 0), 1500, merchant = "Cafe")
        assertEquals(
            LateNightSpend(count = 1, totalPaise = 1500, latestMs = at(2026, 3, 15, 2, 0)),
            Conscience.detectLateNightSpend(mixed, now),
        )
        assertEquals(listOf("renewal", "subscription", "recharge"), Conscience.LATE_NIGHT_EXEMPT_WORDS)
    }

    @Test
    fun lateNightMissingMerchantIsNotExempt() {
        val now = at(2026, 3, 15, 12)
        val bare = tx(at(2026, 3, 15, 3, 0), 1200, merchant = null)
        assertEquals(
            LateNightSpend(count = 1, totalPaise = 1200, latestMs = at(2026, 3, 15, 3, 0)),
            Conscience.detectLateNightSpend(listOf(bare), now),
        )
    }

    @Test
    fun lateNightLookbackWindowIsExclusiveEdgeInclusiveNow() {
        val now = at(2026, 3, 15, 4, 0) // edge = Apr 14 04:00
        val txs = listOf(
            tx(at(2026, 3, 14, 4, 0, 0, 0), 1111), // exactly at edge: excluded
            tx(at(2026, 3, 14, 4, 0, 0, 1), 2222), // 1ms inside: included
            tx(now, 3333), // exactly now: included
        )
        assertEquals(
            LateNightSpend(count = 2, totalPaise = 5555, latestMs = now),
            Conscience.detectLateNightSpend(txs, now),
        )
    }

    @Test
    fun lateNightInvalidHoursOrLookbackReturnNull() {
        val now = at(2026, 3, 15, 12)
        val txs = listOf(tx(at(2026, 3, 15, 3, 0), 1000))
        // Representable sub-cases. EXCLUDED: startHour 2.5, endHour 4.5,
        // lookbackMs NaN - fractional/NaN unrepresentable in the Int/Long API.
        for (opts in listOf(
            LateNightOptions(startHour = 24),
            LateNightOptions(startHour = -1),
            LateNightOptions(endHour = 24),
            LateNightOptions(endHour = -1),
            LateNightOptions(lookbackMs = 0),
            LateNightOptions(lookbackMs = -1000),
        )) {
            assertNull(Conscience.detectLateNightSpend(txs, now, opts))
        }
    }

    @Test
    fun lateNightZeroQualifyingRowsReturnsNullCustomWrapAndNonWrapRanges() {
        val now = at(2026, 3, 15, 12)
        assertNull(Conscience.detectLateNightSpend(listOf(tx(at(2026, 3, 15, 10, 0), 1000)), now))
        assertNull(Conscience.detectLateNightSpend(emptyList(), now))

        val wrap = listOf(
            tx(at(2026, 3, 14, 22, 0), 100), // in [22,6)
            tx(at(2026, 3, 15, 5, 59), 200), // in
            tx(at(2026, 3, 15, 6, 0), 77777), // out
        )
        assertEquals(
            LateNightSpend(count = 2, totalPaise = 300, latestMs = at(2026, 3, 15, 5, 59)),
            Conscience.detectLateNightSpend(wrap, now, LateNightOptions(startHour = 22, endHour = 6)),
        )

        val plain = listOf(
            tx(at(2026, 3, 15, 2, 0), 400), // in [1,4)
            tx(at(2026, 3, 15, 0, 30), 77777), // out
            tx(at(2026, 3, 15, 5, 0), 77777), // out
        )
        assertEquals(
            LateNightSpend(count = 1, totalPaise = 400, latestMs = at(2026, 3, 15, 2, 0)),
            Conscience.detectLateNightSpend(plain, now, LateNightOptions(startHour = 1, endHour = 4)),
        )
    }

    @Test
    fun lateNightTransferDeletedIncomeFutureRowsExcludedTotalOverflowNull() {
        val now = at(2026, 3, 15, 12)
        val txs = listOf(
            tx(at(2026, 3, 15, 3, 0), 1000),
            tx(at(2026, 3, 15, 3, 10), 77777, category = "Transfer"),
            tx(at(2026, 3, 15, 3, 20), 77777, paymentMethod = "TRANSFER"),
            tx(at(2026, 3, 15, 3, 30), 77777, isDeleted = true),
            tx(at(2026, 3, 15, 3, 40), 77777, isIncome = true),
            tx(at(2026, 3, 15, 23, 0), 77777), // future vs now
        )
        assertEquals(
            LateNightSpend(count = 1, totalPaise = 1000, latestMs = at(2026, 3, 15, 3, 0)),
            Conscience.detectLateNightSpend(txs, now),
        )

        val big = listOf(tx(at(2026, 3, 15, 3, 0), MAX), tx(at(2026, 3, 15, 3, 30), 1))
        assertNull(Conscience.detectLateNightSpend(big, now))
    }

    // ---------- detectWeeklySpike ----------
    // NOW = Wed Apr 15 2026 noon. Current week starts Mon Apr 13.
    // Prior complete weeks start Apr 6 (-1), Mar 30 (-2), Mar 23 (-3), Mar 16 (-4), Mar 9 (-5).
    private val W_NOW = at(2026, 3, 15, 12)
    private val CUR = at(2026, 3, 14, 12) // current week
    private val W1 = at(2026, 3, 7, 12)
    private val W2 = at(2026, 2, 31, 12)
    private val W3 = at(2026, 2, 24, 12)
    private val W4 = at(2026, 2, 17, 12)
    private val W5 = at(2026, 2, 10, 12)

    @Test
    fun weeklyFiresAtExactly15xUsualOnPartialCurrentWeek() {
        val txs = listOf(tx(W1, 10000), tx(W2, 10000), tx(CUR, 15000))
        assertEquals(
            WeeklySpike(currentWeekPaise = 15000, usualWeekPaise = 10000, excessPaise = 5000, pctOver = 50),
            Conscience.detectWeeklySpike(txs, W_NOW),
        )
    }

    @Test
    fun weeklyNoFireBelow15x149xAnd1PaiseUnder() {
        val base = listOf(tx(W1, 10000), tx(W2, 10000))
        assertNull(Conscience.detectWeeklySpike(base + tx(CUR, 14900), W_NOW))
        assertNull(Conscience.detectWeeklySpike(base + tx(CUR, 14999), W_NOW))
    }

    @Test
    fun weeklyFloorMeanUsualAndHalfUpPctOver() {
        // baselines 10001 + 10000 -> floor mean 10000; current 15555 -> excess 5555 -> 56%
        val txs = listOf(tx(W1, 10001), tx(W2, 10000), tx(CUR, 15555))
        assertEquals(
            WeeklySpike(currentWeekPaise = 15555, usualWeekPaise = 10000, excessPaise = 5555, pctOver = 56),
            Conscience.detectWeeklySpike(txs, W_NOW),
        )
    }

    @Test
    fun weeklyPctOverAbove2Pow53ExercisesExactPath() {
        // Held-out. excessPaise*100 = 9_007_199_254_741_000 > 2^53, so the
        // oracle's double intermediate is at its rounding boundary. Golden
        // recorded from the JS oracle: pctOver 90071992547 (both paths agree
        // here; a few paise higher the oracle's double path can differ by 1,
        // as documented in Conscience's KDoc).
        val txs = listOf(tx(W1, 100000), tx(W2, 100000), tx(CUR, 90071992647410))
        assertEquals(
            WeeklySpike(
                currentWeekPaise = 90071992647410,
                usualWeekPaise = 100000,
                excessPaise = 90071992547410,
                pctOver = 90071992547,
            ),
            Conscience.detectWeeklySpike(txs, W_NOW),
        )
    }

    @Test
    fun weeklyFewerThan2BaselineWeeksOrOnlyWeek5RowReturnsNull() {
        assertNull(Conscience.detectWeeklySpike(listOf(tx(W1, 10000), tx(CUR, 99999)), W_NOW))
        assertNull(Conscience.detectWeeklySpike(listOf(tx(CUR, 99999)), W_NOW))
        // Week -5 is outside the 4-week baseline window: only 1 baseline in-window.
        assertNull(Conscience.detectWeeklySpike(listOf(tx(W1, 10000), tx(W5, 10000), tx(CUR, 99999)), W_NOW))
        // Zero-spend counted rows do not create a baseline week.
        assertNull(Conscience.detectWeeklySpike(listOf(tx(W1, 10000), tx(W2, 0), tx(CUR, 99999)), W_NOW))
    }

    @Test
    fun weeklyBaselinesAreUpTo4PriorCompleteWeeksWithSpendWeek5Ignored() {
        val txs = listOf(
            tx(W1, 10000), tx(W2, 10000), tx(W3, 10000), tx(W4, 10000),
            tx(W5, 999999),
            tx(CUR, 15000),
        )
        assertEquals(
            WeeklySpike(currentWeekPaise = 15000, usualWeekPaise = 10000, excessPaise = 5000, pctOver = 50),
            Conscience.detectWeeklySpike(txs, W_NOW),
        )
    }

    @Test
    fun weeklyLevelShiftSuppressionPreviousWeekAtOrAbove15xUsualSuppresses() {
        // baselines [15000, 5000, 10000, 10000] -> usual 10000; prev 15000*2 >= 3*10000.
        val suppressed = listOf(
            tx(W1, 15000), tx(W2, 5000), tx(W3, 10000), tx(W4, 10000),
            tx(CUR, 20000),
        )
        assertNull(Conscience.detectWeeklySpike(suppressed, W_NOW))

        // Just below: prev 14999*2 < 3*10000 -> not suppressed, spike fires.
        val firing = listOf(
            tx(W1, 14999), tx(W2, 5001), tx(W3, 10000), tx(W4, 10000),
            tx(CUR, 15000),
        )
        assertEquals(
            WeeklySpike(currentWeekPaise = 15000, usualWeekPaise = 10000, excessPaise = 5000, pctOver = 50),
            Conscience.detectWeeklySpike(firing, W_NOW),
        )
    }

    @Test
    fun weeklyTransferDeletedIncomeFutureRowsNeverCountInCurrentOrBaselines() {
        val txs = listOf(
            tx(W1, 10000), tx(W2, 10000),
            tx(W1, 88888, isDeleted = true),
            tx(W2, 88888, category = "Transfer"),
            tx(CUR, 15000),
            tx(CUR, 88888, paymentMethod = "TRANSFER"),
            tx(CUR, 88888, isIncome = true),
            tx(at(2026, 3, 16, 12), 88888), // future Monday
        )
        assertEquals(
            WeeklySpike(currentWeekPaise = 15000, usualWeekPaise = 10000, excessPaise = 5000, pctOver = 50),
            Conscience.detectWeeklySpike(txs, W_NOW),
        )
    }

    @Test
    fun weeklyEmptyCurrentWeekReturnsNullOverflowingWeekSumReturnsNull() {
        assertNull(Conscience.detectWeeklySpike(listOf(tx(W1, 10000), tx(W2, 10000)), W_NOW))
        val overflow = listOf(
            tx(W1, MAX), tx(W1, 1), tx(W2, 10000), tx(CUR, 15000),
        )
        assertNull(Conscience.detectWeeklySpike(overflow, W_NOW))
    }

    @Test
    fun weeklyMondayStartWeeksAcrossDecJanYearBoundary() {
        // NOW = Fri Jan 2 2026 noon; current week starts Mon Dec 29 2025.
        // Dec 28 (Sun) belongs to week -1, Dec 29 00:00 to the current week.
        val now = at(2026, 0, 2, 12)
        val txs = listOf(
            tx(at(2025, 11, 28, 12), 10000), // week -1 (Sun)
            tx(at(2025, 11, 16, 12), 10000), // week -2
            tx(at(2025, 11, 29, 0, 0), 14000), // current week, first minute
            tx(at(2026, 0, 1, 12), 1000), // current week, new year
        )
        assertEquals(
            WeeklySpike(currentWeekPaise = 15000, usualWeekPaise = 10000, excessPaise = 5000, pctOver = 50),
            Conscience.detectWeeklySpike(txs, now),
        )
    }
}
