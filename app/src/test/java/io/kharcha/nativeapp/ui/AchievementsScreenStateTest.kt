package io.kharcha.nativeapp.ui

import io.kharcha.logic.AchievementTxLike
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AchievementsScreenStateTest {

    private lateinit var originalZone: TimeZone

    private val zone: ZoneId = ZoneId.of("UTC")
    private val nowMs: Long = LocalDate.of(2026, 5, 20)
        .atTime(12, 0)
        .atZone(ZoneId.of("UTC"))
        .toInstant()
        .toEpochMilli()

    @Before
    fun pinUtc() {
        originalZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreZone() {
        TimeZone.setDefault(originalZone)
    }

    private fun tx(
        daysAgo: Long = 0,
        amountPaise: Long = 10_000,
        category: String = "Food",
        paymentMethod: String? = "UPI",
        isDeleted: Boolean? = false,
        isIncome: Boolean = false,
    ): AchievementTxLike = AchievementTxLike(
        amountPaise = amountPaise,
        isIncome = isIncome,
        category = category,
        paymentMethod = paymentMethod,
        isDeleted = isDeleted,
        timestampMs = nowMs - TimeUnit.DAYS.toMillis(daysAgo),
    )

    @Test
    fun emptyInputKeepsCatalogueOrderAndAllLocked() {
        val rows = achievementRows(emptyList(), nowMs, zone)

        assertEquals(
            listOf(
                "first-transaction",
                "week-of-logging",
                "month-of-logging",
                "first-hundred-transactions",
                "big-saver-month",
            ),
            rows.map { it.id },
        )
        assertTrue(rows.none { it.unlocked })
        assertEquals(0, unlockedAchievementCount(rows))
        assertEquals("Log your first transaction", rows[0].statusLine)
        assertEquals("0 of 7 days · Log 7 more days in a row", rows[1].statusLine)
        assertEquals("0 of 20 days", rows[2].statusLine)
        assertEquals("0 of 100 transactions", rows[3].statusLine)
        assertEquals("Saved at least 20% of income in a full month", rows[4].statusLine)
    }

    @Test
    fun firstCountedTransactionUnlocksFirstStepsWithRealDate() {
        val rows = achievementRows(listOf(tx()), nowMs, zone)
        val first = rows.first { it.id == "first-transaction" }

        assertTrue(first.unlocked)
        assertEquals(nowMs, first.unlockedAtMs)
        assertEquals("Unlocked 20 May 2026", first.statusLine)
        assertEquals(1, unlockedAchievementCount(rows))
    }

    @Test
    fun uncountedRowsNeverUnlockOrProgress() {
        val rows = listOf(
            tx(category = "Transfer"),
            tx(paymentMethod = "TRANSFER"),
            tx(isDeleted = true),
            tx(amountPaise = 0),
            tx().copy(timestampMs = nowMs + 1_000),
        )

        assertEquals(0, countedTransactions(rows, nowMs).size)
        val achievements = achievementRows(rows, nowMs, zone)
        assertTrue(achievements.none { it.unlocked })
        assertEquals("Log your first transaction", achievements[0].statusLine)
    }

    @Test
    fun weekHintClampsRemainingAtZero() {
        assertEquals("0 of 7 days · Log 7 more days in a row", weekOfLoggingHint(0))
        assertEquals("6 of 7 days · Log 1 more day in a row", weekOfLoggingHint(6))
        assertEquals("7 of 7 days · Log 0 more days in a row", weekOfLoggingHint(7))
        assertEquals("8 of 7 days · Log 0 more days in a row", weekOfLoggingHint(8))
    }

    @Test
    fun sevenConsecutiveDaysUnlockWeekOfLogging() {
        val rows = (0L..6L).map { tx(daysAgo = it) }

        assertEquals(7, currentStreakDayCount(rows, nowMs, zone))
        val week = achievementRows(rows, nowMs, zone).first { it.id == "week-of-logging" }
        assertTrue(week.unlocked)
        assertEquals("Unlocked 20 May 2026", week.statusLine)
    }

    @Test
    fun streakTrailsFromYesterdayWhenTodayIsUnlogged() {
        val rows = listOf(tx(daysAgo = 1), tx(daysAgo = 2), tx(daysAgo = 3))

        assertEquals(3, currentStreakDayCount(rows, nowMs, zone))
        val week = achievementRows(rows, nowMs, zone).first { it.id == "week-of-logging" }
        assertFalse(week.unlocked)
        assertEquals("3 of 7 days · Log 4 more days in a row", week.statusLine)
    }

    @Test
    fun duplicateRowsOnOneDayCountOnceForStreak() {
        val rows = listOf(tx(daysAgo = 0), tx(daysAgo = 0), tx(daysAgo = 1))

        assertEquals(2, distinctDayNumbers(countedTransactions(rows, nowMs), zone).size)
        assertEquals(2, currentStreakDayCount(rows, nowMs, zone))
    }

    @Test
    fun monthUnlocksOnTwentyDistinctNonConsecutiveDays() {
        val rows = (0 until 20).map { tx(daysAgo = it * 2L) }

        val achievements = achievementRows(rows, nowMs, zone)
        assertFalse(achievements.first { it.id == "week-of-logging" }.unlocked)
        assertTrue(achievements.first { it.id == "month-of-logging" }.unlocked)
    }

    @Test
    fun monthProgressCountsDistinctDaysNotRows() {
        val rows = (0 until 20).flatMap { day -> listOf(tx(daysAgo = day.toLong()), tx(daysAgo = day.toLong())) }

        assertEquals(20, distinctDayNumbers(countedTransactions(rows, nowMs), zone).size)
        assertTrue(achievementRows(rows, nowMs, zone).first { it.id == "month-of-logging" }.unlocked)
    }

    @Test
    fun hundredTransactionsUnlocksExactlyAtBoundary() {
        val ninetyNine = achievementRows(List(99) { tx() }, nowMs, zone)
        val hundred = achievementRows(List(100) { tx() }, nowMs, zone)

        assertFalse(ninetyNine.first { it.id == "first-hundred-transactions" }.unlocked)
        assertEquals(
            "99 of 100 transactions",
            ninetyNine.first { it.id == "first-hundred-transactions" }.statusLine,
        )
        assertTrue(hundred.first { it.id == "first-hundred-transactions" }.unlocked)
    }

    @Test
    fun formatUnlockDateMatchesShortDayMonthYear() {
        assertEquals("1 Jan 1970", formatUnlockDate(0L, zone))
        assertEquals("20 May 2026", formatUnlockDate(nowMs, zone))
    }
}
