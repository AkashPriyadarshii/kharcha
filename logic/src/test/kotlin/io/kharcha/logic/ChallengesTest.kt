package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

class ChallengesTest {
    private fun local(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDateTime.of(year, month, day, hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun kinds(r: ClassifiedChallengeDays) = r.days.map { it.kind }
    private fun keys(r: ClassifiedChallengeDays) = r.days.map { it.dateKey }

    private fun input(
        startMs: Long, endMs: Long, dailySpendPaise: Map<String, Long>? = emptyMap(),
        dailyLimitPaise: Long = 10000L, graceDaysAllowed: Long = 1L, nowMs: Long,
    ) = ClassifyChallengeDaysInput(startMs, endMs, dailySpendPaise, dailyLimitPaise, graceDaysAllowed, nowMs)

    private fun classified(r: ClassifiedChallengeDays?) = r!!

    @Test fun allCleanMonthCountsEveryPastDayAndStreak() {
        val r = classified(Challenges.classifyChallengeDays(input(local(2026, 1, 1), local(2026, 1, 31), nowMs = local(2026, 2, 1))))
        assertEquals(31, r.days.size)
        assertEquals(31L, r.cleanDays)
        assertEquals(0L, r.graceUsed)
        assertFalse(r.failed)
        assertEquals(31L, r.longestCleanStreak)
        assertEquals("2026-01-01", r.days[0].dateKey)
        assertEquals("2026-01-31", r.days[30].dateKey)
        assertTrue(kinds(r).all { it == ChallengeDayKind.CLEAN })
        assertEquals(100L, Challenges.challengeProgressPct(r, r.days.size.toLong()))
    }

    @Test fun graceAbsorbsFirstOverspendSecondFails() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(local(2026, 1, 1), local(2026, 1, 5), mapOf("2026-01-02" to 20000L, "2026-01-04" to 20000L), nowMs = local(2026, 1, 6)),
            ),
        )
        assertEquals(
            listOf(ChallengeDayKind.CLEAN, ChallengeDayKind.GRACE, ChallengeDayKind.CLEAN, ChallengeDayKind.SPENT, ChallengeDayKind.CLEAN),
            kinds(r),
        )
        assertEquals(1L, r.graceUsed)
        assertTrue(r.failed)
        assertEquals(3L, r.cleanDays)
        assertEquals(1L, r.longestCleanStreak)
    }

    @Test fun graceWithNoLaterOverspendDoesNotFail() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(local(2026, 1, 1), local(2026, 1, 3), mapOf("2026-01-02" to 10001L), nowMs = local(2026, 1, 4)),
            ),
        )
        assertEquals(listOf(ChallengeDayKind.CLEAN, ChallengeDayKind.GRACE, ChallengeDayKind.CLEAN), kinds(r))
        assertFalse(r.failed)
        assertEquals(1L, r.graceUsed)
    }

    @Test fun todayIsTodayOpenNeverCleanGraceOrFail() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(
                    local(2026, 1, 1), local(2026, 1, 10),
                    mapOf("2026-01-02" to 20000L, "2026-01-05" to 999999L, "2026-01-07" to 999999L),
                    nowMs = local(2026, 1, 5, 9),
                ),
            ),
        )
        assertEquals(ChallengeDayKind.TODAY_OPEN, r.days[4].kind)
        assertEquals("2026-01-05", r.days[4].dateKey)
        assertEquals(
            listOf(ChallengeDayKind.CLEAN, ChallengeDayKind.GRACE, ChallengeDayKind.CLEAN, ChallengeDayKind.CLEAN),
            kinds(r).subList(0, 4),
        )
        assertEquals(List(5) { ChallengeDayKind.FUTURE }, kinds(r).subList(5, 10))
        assertEquals(3L, r.cleanDays)
        assertEquals(1L, r.graceUsed)
        assertFalse(r.failed)
    }

    @Test fun futureDaysNeverCleanEvenWithMissingSpend() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(local(2026, 1, 1), local(2026, 1, 4), graceDaysAllowed = 0L, nowMs = local(2026, 1, 2)),
            ),
        )
        assertEquals(
            listOf(ChallengeDayKind.CLEAN, ChallengeDayKind.TODAY_OPEN, ChallengeDayKind.FUTURE, ChallengeDayKind.FUTURE),
            kinds(r),
        )
        assertEquals(1L, r.cleanDays)
        assertEquals(1L, r.longestCleanStreak)
    }

    @Test fun missingSpendKeysCountAsZeroCleanForPastDays() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(local(2026, 3, 1), local(2026, 3, 3), mapOf("2026-03-02" to 5000L), graceDaysAllowed = 0L, nowMs = local(2026, 3, 4)),
            ),
        )
        assertEquals(List(3) { ChallengeDayKind.CLEAN }, kinds(r))
        assertEquals(3L, r.cleanDays)
    }

    // JS Map and record inputs both collapse to Kotlin Map (record form used everywhere above).
    @Test fun mapInputSupported() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(local(2026, 1, 1), local(2026, 1, 2), linkedMapOf("2026-01-01" to 10001L), dailyLimitPaise = 10000L, nowMs = local(2026, 1, 3)),
            ),
        )
        assertEquals(listOf(ChallengeDayKind.GRACE, ChallengeDayKind.CLEAN), kinds(r))
    }

    @Test fun limitBoundarySpendEqualsLimitCleanPlus1GraceThenSpent() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(
                    local(2026, 1, 1), local(2026, 1, 3),
                    mapOf("2026-01-01" to 10000L, "2026-01-02" to 10001L, "2026-01-03" to 10001L),
                    nowMs = local(2026, 1, 4),
                ),
            ),
        )
        assertEquals(listOf(ChallengeDayKind.CLEAN, ChallengeDayKind.GRACE, ChallengeDayKind.SPENT), kinds(r))
        assertTrue(r.failed)
        assertEquals(1L, r.cleanDays)
    }

    @Test fun graceResetsCleanStreak() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(local(2026, 1, 1), local(2026, 1, 6), mapOf("2026-01-03" to 20000L), nowMs = local(2026, 1, 7)),
            ),
        )
        assertEquals(
            listOf(ChallengeDayKind.CLEAN, ChallengeDayKind.CLEAN, ChallengeDayKind.GRACE, ChallengeDayKind.CLEAN, ChallengeDayKind.CLEAN, ChallengeDayKind.CLEAN),
            kinds(r),
        )
        assertEquals(3L, r.longestCleanStreak)
        assertEquals(5L, r.cleanDays)
        assertFalse(r.failed)
    }

    @Test fun spentDayAlsoResetsCleanStreak() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(local(2026, 1, 1), local(2026, 1, 5), mapOf("2026-01-03" to 20000L), graceDaysAllowed = 0L, nowMs = local(2026, 1, 6)),
            ),
        )
        assertEquals(
            listOf(ChallengeDayKind.CLEAN, ChallengeDayKind.CLEAN, ChallengeDayKind.SPENT, ChallengeDayKind.CLEAN, ChallengeDayKind.CLEAN),
            kinds(r),
        )
        assertEquals(2L, r.longestCleanStreak)
        assertTrue(r.failed)
    }

    @Test fun monthBoundaryWindowIteratesLocalCalendarDays() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(local(2026, 1, 30), local(2026, 2, 2), graceDaysAllowed = 0L, nowMs = local(2026, 2, 3)),
            ),
        )
        assertEquals(listOf("2026-01-30", "2026-01-31", "2026-02-01", "2026-02-02"), keys(r))
        assertEquals(4L, r.cleanDays)
        assertEquals(4L, r.longestCleanStreak)
    }

    @Test fun leapFeb29WindowValid() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(local(2024, 2, 28), local(2024, 3, 1), mapOf("2024-02-29" to 10000L), graceDaysAllowed = 0L, nowMs = local(2024, 3, 2)),
            ),
        )
        assertEquals(listOf("2024-02-28", "2024-02-29", "2024-03-01"), keys(r))
        assertEquals(3L, r.cleanDays)
    }

    @Test fun nonLeapFebHasNoFeb29() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(local(2026, 2, 28), local(2026, 3, 1), graceDaysAllowed = 0L, nowMs = local(2026, 3, 2)),
            ),
        )
        assertEquals(listOf("2026-02-28", "2026-03-01"), keys(r))
    }

    @Test fun graceEqualToTotalDaysValid() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(
                    local(2026, 1, 1), local(2026, 1, 3),
                    mapOf("2026-01-01" to 20000L, "2026-01-02" to 20000L, "2026-01-03" to 20000L),
                    graceDaysAllowed = 3L, nowMs = local(2026, 1, 4),
                ),
            ),
        )
        assertEquals(List(3) { ChallengeDayKind.GRACE }, kinds(r))
        assertEquals(3L, r.graceUsed)
        assertFalse(r.failed)
        assertEquals(0L, r.cleanDays)
        assertEquals(0L, r.longestCleanStreak)
    }

    @Test fun singleDayWindowEntirelyTodayIsTodayOpen() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(local(2026, 1, 1, 0), local(2026, 1, 1, 23), mapOf("2026-01-01" to 0L), graceDaysAllowed = 0L, nowMs = local(2026, 1, 1, 12)),
            ),
        )
        assertEquals(listOf(ChallengeDayKind.TODAY_OPEN), kinds(r))
        assertEquals(0L, r.cleanDays)
        assertFalse(r.failed)
    }

    // EXCLUDED invalid inputs: NaN/±Infinity timestamps, fractional/unsafe limit (>MAX via 2^53 kept as Long check),
    // fractional grace, null input record shape partially kept (null input + null spend map).
    @Test fun invalidInputsReturnNull() {
        val valid = input(local(2026, 1, 1), local(2026, 1, 3), nowMs = local(2026, 1, 4))
        assertNull(Challenges.classifyChallengeDays(null))
        assertNull(Challenges.classifyChallengeDays(valid.copy(startMs = local(2026, 1, 3), endMs = local(2026, 1, 1))))
        // JS 1e20 overflows Long; 9e18 is outside JS Date range.
        assertNull(Challenges.classifyChallengeDays(valid.copy(startMs = 9_000_000_000_000_000L)))
        assertNull(Challenges.classifyChallengeDays(valid.copy(dailyLimitPaise = 0L)))
        assertNull(Challenges.classifyChallengeDays(valid.copy(dailyLimitPaise = -100L)))
        assertNull(Challenges.classifyChallengeDays(valid.copy(dailyLimitPaise = 9007199254740992L)))
        assertNull(Challenges.classifyChallengeDays(valid.copy(graceDaysAllowed = -1L)))
        assertNull(Challenges.classifyChallengeDays(valid.copy(graceDaysAllowed = 4L)))
        assertNull(Challenges.classifyChallengeDays(valid.copy(dailySpendPaise = null)))
        assertNotNull(Challenges.classifyChallengeDays(valid))
    }

    // EXCLUDED invalid spend values: NaN/Infinity/fractional/string (Long map); -1 kept.
    @Test fun invalidSpendValueOnPastDayReturnsNull() {
        assertNull(
            Challenges.classifyChallengeDays(
                input(local(2026, 1, 1), local(2026, 1, 2), mapOf("2026-01-01" to -1L), nowMs = local(2026, 1, 3)),
            ),
        )
    }

    // Adapted from JS child-process TZ test: set JVM default TZ to Africa/Cairo (springs forward
    // Apr 24 2026 00:00 -> 01:00) and restore. JS cursor-retention bug must not recur.
    @Test fun dstSkippedMidnightResetsCursorToEachLocalBoundaryCairo() {
        val prev = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Africa/Cairo"))
            val r = classified(
                Challenges.classifyChallengeDays(
                    input(local(2026, 4, 22), local(2026, 4, 28), graceDaysAllowed = 0L, nowMs = local(2026, 4, 27)),
                ),
            )
            assertEquals(7, r.days.size)
            assertEquals(
                listOf("2026-04-22", "2026-04-23", "2026-04-24", "2026-04-25", "2026-04-26", "2026-04-27", "2026-04-28"),
                keys(r),
            )
            assertEquals(
                listOf(
                    ChallengeDayKind.CLEAN, ChallengeDayKind.CLEAN, ChallengeDayKind.CLEAN, ChallengeDayKind.CLEAN,
                    ChallengeDayKind.CLEAN, ChallengeDayKind.TODAY_OPEN, ChallengeDayKind.FUTURE,
                ),
                kinds(r),
            )
        } finally {
            TimeZone.setDefault(prev)
        }
    }

    @Test fun progressPctFloors() {
        val r = classified(
            Challenges.classifyChallengeDays(
                input(local(2026, 1, 1), local(2026, 1, 3), mapOf("2026-01-03" to 20000L), graceDaysAllowed = 0L, nowMs = local(2026, 1, 4)),
            ),
        )
        assertEquals(2L, r.cleanDays)
        assertEquals(66L, Challenges.challengeProgressPct(r, 3L))
        assertEquals(99L, Challenges.challengeProgressPct(r.copy(cleanDays = 996L), 1000L))
        assertEquals(0L, Challenges.challengeProgressPct(r.copy(cleanDays = 0L), 7L))
        assertEquals(100L, Challenges.challengeProgressPct(r.copy(cleanDays = 7L), 7L))
        assertEquals(33L, Challenges.challengeProgressPct(r.copy(cleanDays = 1L), 3L))
    }

    // EXCLUDED: fractional/NaN totalDays & cleanDays, missing cleanDays field.
    @Test fun progressPctInvalidInputsReturnNull() {
        assertNull(Challenges.challengeProgressPct(null, 3L))
        val one = ClassifiedChallengeDays(emptyList(), 1L, 0L, false, 0L)
        assertNull(Challenges.challengeProgressPct(one, 0L))
        assertNull(Challenges.challengeProgressPct(one, -3L))
        assertNull(Challenges.challengeProgressPct(one.copy(cleanDays = -1L), 3L))
        assertNull(Challenges.challengeProgressPct(one.copy(cleanDays = 4L), 3L))
    }
}
