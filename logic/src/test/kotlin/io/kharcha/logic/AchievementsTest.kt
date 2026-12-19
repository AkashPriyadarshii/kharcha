package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class AchievementsTest {
    private fun local(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun dayStart(year: Int, month: Int, day: Int): Long =
        LocalDateTime.of(year, month, day, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun tx(timestampMs: Long, overrides: AchievementTxLike.() -> AchievementTxLike = { this }) =
        AchievementTxLike(1000L, false, "Food", timestampMs = timestampMs).overrides()

    private fun find(result: List<AchievementUnlock>, id: String) = result.firstOrNull { it.id == id }
    private fun ids(result: List<AchievementUnlock>) = result.map { it.id }
    private val now = local(2026, 2, 15)

    @Test fun emptyInputReturnsEmpty() {
        assertEquals(emptyList<AchievementUnlock>(), Achievements.detectAchievements(emptyList(), now))
    }

    // EXCLUDED invalid nowMs: NaN/±Infinity (Long API); out-of-Date-range kept below via big Long.
    @Test fun invalidNowMsReturnsEmpty() {
        val rows = listOf(tx(local(2026, 1, 1)))
        assertEquals(emptyList<AchievementUnlock>(), Achievements.detectAchievements(rows, 9_000_000_000_000_000L))
        assertEquals(emptyList<AchievementUnlock>(), Achievements.detectAchievements(rows, -9_000_000_000_000_000L))
    }

    @Test fun oneExpenseRowOnlyFirstTransaction() {
        val ts = local(2026, 1, 1, 9, 30)
        assertEquals(listOf(AchievementUnlock("first-transaction", ts)), Achievements.detectAchievements(listOf(tx(ts)), now))
    }

    @Test fun oneIncomeRowOnlyFirstTransaction() {
        val ts = local(2026, 2, 3, 18, 5)
        assertEquals(
            listOf(AchievementUnlock("first-transaction", ts)),
            Achievements.detectAchievements(listOf(tx(ts) { copy(isIncome = true, category = "Salary") }), now),
        )
    }

    @Test fun sixDayStreakNoWeekBadgeSeventhUnlocksAtLocalStart() {
        val six = listOf(
            tx(local(2026, 1, 29)), tx(local(2026, 1, 30)), tx(local(2026, 1, 31)),
            tx(local(2026, 2, 1)), tx(local(2026, 2, 2)), tx(local(2026, 2, 3)),
        )
        assertNull(find(Achievements.detectAchievements(six, now), "week-of-logging"))
        val seven = six + tx(local(2026, 2, 4, 23, 59))
        assertEquals(
            AchievementUnlock("week-of-logging", dayStart(2026, 2, 4)),
            find(Achievements.detectAchievements(seven, now), "week-of-logging"),
        )
    }

    @Test fun gapDayResetsWeekStreak() {
        val rows = mutableListOf<AchievementTxLike>()
        for (d in 1..6) rows.pushTx(local(2026, 1, d))
        for (d in 8..13) rows.pushTx(local(2026, 1, d))
        assertNull(find(Achievements.detectAchievements(rows, now), "week-of-logging"))
        val unlocked = find(Achievements.detectAchievements(rows + tx(local(2026, 1, 14)), now), "week-of-logging")
        assertEquals(AchievementUnlock("week-of-logging", dayStart(2026, 1, 14)), unlocked)
    }

    private fun MutableList<AchievementTxLike>.pushTx(ts: Long) { add(tx(ts)) }

    @Test fun twentyDistinctDaysUnlockMonthOfLoggingDuplicatesDoNotCount() {
        val rows = mutableListOf<AchievementTxLike>()
        for (d in 1..19) rows.pushTx(local(2026, 1, d))
        rows.pushTx(local(2026, 1, 19, 20))
        assertNull(find(Achievements.detectAchievements(rows, now), "month-of-logging"))
        rows.pushTx(local(2026, 1, 20, 8, 15))
        rows.pushTx(local(2026, 1, 20, 21))
        assertEquals(
            AchievementUnlock("month-of-logging", dayStart(2026, 1, 20)),
            find(Achievements.detectAchievements(rows, now), "month-of-logging"),
        )
    }

    @Test fun hundredthCountedRowUnlocksAtItsExactTs() {
        val base = local(2026, 1, 1, 0, 30)
        val rows = mutableListOf<AchievementTxLike>()
        for (i in 0 until 99) rows.pushTx(base + i * 3_600_000L)
        val later = base + 300 * 3_600_000L
        assertNull(find(Achievements.detectAchievements(rows, later), "first-hundred-transactions"))
        val hundredthTs = base + 99 * 3_600_000L
        rows.pushTx(hundredthTs)
        assertEquals(
            AchievementUnlock("first-hundred-transactions", hundredthTs),
            find(Achievements.detectAchievements(rows.reversed(), later), "first-hundred-transactions"),
        )
    }

    @Test fun bigSaverQualifiesAt30PctUnlocksNextMonthStart() {
        val rows = listOf(
            tx(local(2026, 1, 5)) { copy(isIncome = true, category = "Salary", amountPaise = 100000L) },
            tx(local(2026, 1, 10)) { copy(amountPaise = 70000L) },
        )
        assertEquals(
            AchievementUnlock("big-saver-month", dayStart(2026, 2, 1)),
            find(Achievements.detectAchievements(rows, local(2026, 2, 15)), "big-saver-month"),
        )
    }

    @Test fun bigSaverDoesNotQualifyForIncomeOnlyMonth() {
        val onlyIncome = listOf(tx(local(2026, 1, 5)) { copy(isIncome = true, category = "Salary", amountPaise = 1L) })
        assertNull(find(Achievements.detectAchievements(onlyIncome, local(2026, 2, 15)), "big-saver-month"))
        val bigIncomeNoSpend = listOf(tx(local(2026, 1, 5)) { copy(isIncome = true, category = "Salary", amountPaise = 100000L) })
        assertNull(find(Achievements.detectAchievements(bigIncomeNoSpend, local(2026, 2, 15)), "big-saver-month"))
    }

    @Test fun bigSaverQualifiesWithIncomeAndSmallSpend() {
        val rows = listOf(
            tx(local(2026, 1, 5)) { copy(isIncome = true, category = "Salary", amountPaise = 100000L) },
            tx(local(2026, 1, 10)) { copy(amountPaise = 100L) },
        )
        assertEquals(
            AchievementUnlock("big-saver-month", dayStart(2026, 2, 1)),
            find(Achievements.detectAchievements(rows, local(2026, 2, 15)), "big-saver-month"),
        )
    }

    @Test fun bigSaverDoesNotQualifyAt10Pct() {
        val rows = listOf(
            tx(local(2026, 1, 5)) { copy(isIncome = true, category = "Salary", amountPaise = 100000L) },
            tx(local(2026, 1, 10)) { copy(amountPaise = 90000L) },
        )
        assertNull(find(Achievements.detectAchievements(rows, local(2026, 2, 15)), "big-saver-month"))
    }

    @Test fun currentPartialMonthNeverQualifiesBigSaver() {
        val rows = listOf(
            tx(local(2026, 2, 5)) { copy(isIncome = true, category = "Salary", amountPaise = 100000L) },
            tx(local(2026, 2, 6)) { copy(amountPaise = 10000L) },
        )
        assertNull(find(Achievements.detectAchievements(rows, local(2026, 2, 20)), "big-saver-month"))
    }

    @Test fun bigSaverUsesEarliestQualifyingMonthOnly() {
        val rows = listOf(
            tx(local(2025, 12, 5)) { copy(isIncome = true, category = "Salary", amountPaise = 100000L) },
            tx(local(2025, 12, 10)) { copy(amountPaise = 50000L) },
            tx(local(2026, 1, 5)) { copy(isIncome = true, category = "Salary", amountPaise = 100000L) },
            tx(local(2026, 1, 10)) { copy(amountPaise = 50000L) },
        )
        assertEquals(
            AchievementUnlock("big-saver-month", dayStart(2026, 1, 1)),
            find(Achievements.detectAchievements(rows, local(2026, 3, 15)), "big-saver-month"),
        )
    }

    // EXCLUDED rows: NaN amountPaise, NaN timestampMs (unrepresentable in Long API).
    @Test fun deletedTransferFutureInvalidAmountRowsNeverCount() {
        val bad = listOf(
            tx(local(2026, 1, 1)) { copy(isDeleted = true) },
            tx(local(2026, 1, 2)) { copy(category = "Transfer") },
            tx(local(2026, 1, 3)) { copy(category = "Transfer", isIncome = true) },
            tx(local(2026, 1, 4)) { copy(paymentMethod = "TRANSFER") },
            tx(local(2026, 2, 16)),
            tx(local(2026, 1, 5)) { copy(amountPaise = 0L) },
            tx(local(2026, 1, 6)) { copy(amountPaise = -500L) },
        )
        assertEquals(emptyList<AchievementUnlock>(), Achievements.detectAchievements(bad, now))
    }

    // JS uses ±1e20 (overflow Long); adapted to ±9e15, still outside JS Date range ±8.64e15.
    @Test fun timestampsOutsideJsDateRangeNeverCount() {
        assertEquals(emptyList<AchievementUnlock>(), Achievements.detectAchievements(listOf(tx(-9_000_000_000_000_000L)), now))
        assertEquals(emptyList<AchievementUnlock>(), Achievements.detectAchievements(listOf(tx(9_000_000_000_000_000L)), now))
        val validTs = local(2026, 1, 5, 9)
        val rows = listOf(tx(-9_000_000_000_000_000L), tx(validTs))
        assertEquals(
            listOf(AchievementUnlock("first-transaction", validTs)),
            Achievements.detectAchievements(rows, now),
        )
    }

    @Test fun earlierDeletedRowDoesNotStealFirstTransaction() {
        val validTs = local(2026, 1, 5, 9)
        val rows = listOf(tx(local(2026, 1, 1)) { copy(isDeleted = true) }, tx(validTs))
        assertEquals(
            listOf(AchievementUnlock("first-transaction", validTs)),
            Achievements.detectAchievements(rows, now),
        )
    }

    // Frozen-input JS test: Kotlin immutable inputs by convention.

    @Test fun resultsSortedByUnlockedAtThenId() {
        val rows = mutableListOf<AchievementTxLike>()
        for (d in 1..20) rows.pushTx(local(2026, 1, d))
        val result = Achievements.detectAchievements(rows, now)
        assertEquals(listOf("first-transaction", "week-of-logging", "month-of-logging"), ids(result))
        assertEquals(
            listOf(
                AchievementUnlock("first-transaction", local(2026, 1, 1)),
                AchievementUnlock("week-of-logging", dayStart(2026, 1, 7)),
                AchievementUnlock("month-of-logging", dayStart(2026, 1, 20)),
            ),
            result,
        )
    }

    @Test fun sameDayUnlocksTieBreakById() {
        val rows = listOf(
            tx(local(2026, 1, 26)) { copy(isIncome = true, category = "Salary", amountPaise = 100000L) },
            tx(local(2026, 1, 27)) { copy(amountPaise = 70000L) },
            tx(local(2026, 1, 28)) { copy(amountPaise = 100L) },
            tx(local(2026, 1, 29)) { copy(amountPaise = 100L) },
            tx(local(2026, 1, 30)) { copy(amountPaise = 100L) },
            tx(local(2026, 1, 31)) { copy(amountPaise = 100L) },
            tx(local(2026, 2, 1)) { copy(amountPaise = 100L) },
        )
        val result = Achievements.detectAchievements(rows, local(2026, 2, 10))
        assertEquals(listOf("first-transaction", "big-saver-month", "week-of-logging"), ids(result))
        assertEquals(dayStart(2026, 2, 1), find(result, "big-saver-month")?.unlockedAtMs)
        assertEquals(dayStart(2026, 2, 1), find(result, "week-of-logging")?.unlockedAtMs)
    }
}
