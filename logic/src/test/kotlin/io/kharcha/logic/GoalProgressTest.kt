package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GoalProgressTest {
    private val now = 1_700_000_000_000L
    private val max = 9007199254740991L
    private fun c(txId: String?, amountPaise: Long?, timestampMs: Long? = now - 1000) =
        GoalContributionView(txId, amountPaise, timestampMs)

    @Test fun sumsCountedContributionsFlooredPctRemaining() {
        val r = GoalProgresses.computeGoalProgress(
            GoalInput(10000L, listOf(c("a", 2500L), c("b", 1500L, now))), now,
        )
        assertEquals(GoalProgress(4000L, 6000L, 40L, false), r)
    }

    @Test fun pctFlooredAtEveryBoundary() {
        assertEquals(99L, GoalProgresses.computeGoalProgress(GoalInput(1000L, listOf(c("a", 999L))), now)?.pctFloored)
        assertEquals(99L, GoalProgresses.computeGoalProgress(GoalInput(1000L, listOf(c("a", 990L))), now)?.pctFloored)
        assertEquals(98L, GoalProgresses.computeGoalProgress(GoalInput(1000L, listOf(c("a", 989L))), now)?.pctFloored)
        assertEquals(66L, GoalProgresses.computeGoalProgress(GoalInput(3L, listOf(c("a", 2L))), now)?.pctFloored)
        assertEquals(0L, GoalProgresses.computeGoalProgress(GoalInput(1000L, listOf(c("a", 1L))), now)?.pctFloored)
    }

    @Test fun emptyContributionsIsKnown0PctNotNull() {
        assertEquals(
            GoalProgress(0L, 5000L, 0L, false),
            GoalProgresses.computeGoalProgress(GoalInput(5000L, emptyList()), now),
        )
    }

    @Test fun rawSumOverTargetCaps() {
        assertEquals(
            GoalProgress(1000L, 0L, 100L, true),
            GoalProgresses.computeGoalProgress(GoalInput(1000L, listOf(c("a", 700L), c("b", 700L))), now),
        )
    }

    @Test fun rawSumExactlyAtTargetIsFundedNotCapped() {
        assertEquals(
            GoalProgress(1000L, 0L, 100L, false),
            GoalProgresses.computeGoalProgress(GoalInput(1000L, listOf(c("a", 400L), c("b", 600L))), now),
        )
    }

    @Test fun futureDatedCountTowardNothing() {
        val r = GoalProgresses.computeGoalProgress(
            GoalInput(1000L, listOf(c("past", 100L), c("future", 999999L, now + 1))), now,
        )
        assertEquals(GoalProgress(100L, 900L, 10L, false), r)
    }

    @Test fun timestampExactlyAtNowCountsAfterDoesNot() {
        val r = GoalProgresses.computeGoalProgress(
            GoalInput(1000L, listOf(c("at", 100L, now), c("after", 100L, now + 1))), now,
        )
        assertEquals(100L, r?.savedPaise)
    }

    // EXCLUDED rows (Long API): fractional/NaN/Infinity/unsafe(2^53 as Double) amounts & timestamps,
    // non-string txId (42), string entry. Kept representable equivalents: zero/neg/empty/null.
    @Test fun invalidAmountsTimestampsIdsSkippedIndividually() {
        val r = GoalProgresses.computeGoalProgress(
            GoalInput(
                10000L,
                listOf(
                    c("ok", 1000L), c("zero", 0L), c("neg", -500L), c("null-amt", null),
                    c("null-ts", 1000L, null), c("", 1000L), c(null, 1000L),
                    null, GoalContributionView(null, null, null),
                ),
            ),
            now,
        )
        assertEquals(GoalProgress(1000L, 9000L, 10L, false), r)
    }

    // EXCLUDED invalid targets: fractional/NaN/Infinity/undefined; 2^53 kept (representable, >MAX_SAFE).
    @Test fun invalidTargetReturnsNull() {
        for (target in listOf(0L, -100L, max + 1)) {
            assertNull(GoalProgresses.computeGoalProgress(GoalInput(target, listOf(c("a", 100L))), now))
        }
    }

    // EXCLUDED invalid nowMs: NaN/Infinity/fractional/undefined (Long API).

    @Test fun malformedGoalContributionsShapeReturnsNull() {
        assertNull(GoalProgresses.computeGoalProgress(null, now))
        assertNull(GoalProgresses.computeGoalProgress(GoalInput(1000L, null), now))
    }

    @Test fun duplicateTxIdCountsOnceFirstWins() {
        val r = GoalProgresses.computeGoalProgress(GoalInput(10000L, listOf(c("a", 600L), c("a", 400L), c("b", 100L))), now)
        assertEquals(700L, r?.savedPaise)
    }

    @Test fun duplicateWhoseFirstIsFutureStillBlocksLater() {
        val r = GoalProgresses.computeGoalProgress(GoalInput(10000L, listOf(c("a", 5000L, now + 5000), c("a", 600L))), now)
        assertEquals(0L, r?.savedPaise)
    }

    @Test fun duplicateWhoseFirstHasInvalidAmountStillBlocksLater() {
        val r = GoalProgresses.computeGoalProgress(GoalInput(10000L, listOf(c("a", -1L), c("a", 600L))), now)
        assertEquals(0L, r?.savedPaise)
    }

    @Test fun hugeSafeIntAmountsCapWithoutOverflow() {
        val capped = GoalProgresses.computeGoalProgress(GoalInput(max, listOf(c("a", max), c("b", max))), now)
        assertEquals(GoalProgress(max, 0L, 100L, true), capped)
        val nearFull = GoalProgresses.computeGoalProgress(GoalInput(max, listOf(c("a", max - 1))), now)
        assertEquals(99L, nearFull?.pctFloored)
        assertEquals(false, nearFull?.capped)
    }

    // Frozen-input JS test: Kotlin immutable inputs by convention (structural purity).

    @Test fun goalMonthlyPaceCeilExactDivisionNotCeiledUp() {
        assertEquals(3334L, GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(0L, 10000L, 3L)))
        assertEquals(5000L, GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(0L, 10000L, 2L)))
        assertEquals(1000L, GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(5000L, 10000L, 5L)))
        assertEquals(10000L, GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(0L, 10000L, 1L)))
        assertEquals(1L, GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(9999L, 10000L, 12L)))
    }

    @Test fun alreadyFundedReturns0WithValidMonths() {
        assertEquals(0L, GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(10000L, 10000L, 6L)))
        assertEquals(0L, GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(15000L, 10000L, 6L)))
    }

    // EXCLUDED: fractional/NaN/Infinity monthsLeft.
    @Test fun monthsLeft0OrNegativeReturnsNull() {
        for (m in listOf(0L, -1L)) assertNull(GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(0L, 10000L, m)))
    }

    // EXCLUDED: fractional/NaN/Infinity/undefined target/saved; 2^53 kept.
    @Test fun invalidTargetOrSavedReturnsNull() {
        for (t in listOf(0L, -5L, max + 1)) assertNull(GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(0L, t, 3L)))
        for (s in listOf(-1L, max + 1)) assertNull(GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(s, 10000L, 3L)))
        assertNull(GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(null, 10000L, 3L)))
        assertNull(GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(0L, null, 3L)))
        assertNull(GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(0L, 10000L, null)))
    }

    @Test fun malformedInputNullFundedShortcutDoesNotMaskInvalidMonths() {
        assertNull(GoalProgresses.goalMonthlyPace(null))
        assertNull(GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(10000L, 10000L, 0L)))
    }

    @Test fun hugeValuesCeilExactly() {
        assertEquals(4503599627370496L, GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(0L, max, 2L)))
        assertEquals(1L, GoalProgresses.goalMonthlyPace(GoalMonthlyPaceInput(max - 1, max, 1L)))
    }
}
