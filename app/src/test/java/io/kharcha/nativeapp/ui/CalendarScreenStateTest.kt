package io.kharcha.nativeapp.ui

import io.kharcha.logic.DailyTotal
import io.kharcha.logic.DailyTotals
import io.kharcha.logic.Money
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarScreenStateTest {

    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun ms(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun startOfDay(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun tx(
        id: Long,
        amountPaise: Long,
        timestampMs: Long,
        category: String = "Food",
        isIncome: Boolean = false,
        isDeleted: Boolean = false,
        paymentMethod: String? = null,
        merchant: String = "Merchant $id",
    ) = CalendarTx(
        id = id,
        merchant = merchant,
        category = category,
        amountPaise = amountPaise,
        timestampMs = timestampMs,
        isIncome = isIncome,
        isDeleted = isDeleted,
        paymentMethod = paymentMethod,
    )

    @Test
    fun monthLabelUsesEnglishMonthAndYear() {
        assertEquals("January 2026", monthLabel(CalendarMonth(2026, 0)))
        assertEquals("December 2025", monthLabel(CalendarMonth(2025, 11)))
        // JS Date maps constructor years 0..99 to 1900..1999.
        assertEquals("January 1926", monthLabel(CalendarMonth(26, 0)))
    }

    @Test
    fun firstWeekdayIndexMatchesJsGetDay() {
        // Sunday = 0, like Date#getDay.
        assertEquals(4, firstWeekdayIndex(CalendarMonth(2026, 0))) // Thu 1 Jan 2026
        assertEquals(0, firstWeekdayIndex(CalendarMonth(2026, 2))) // Sun 1 Mar 2026
        assertEquals(4, firstWeekdayIndex(CalendarMonth(2024, 1))) // Thu 1 Feb 2024
    }

    @Test
    fun calendarWeeksPadLeadingAndTrailingBlanks() {
        val jan = calendarDailyTotals(emptyList(), CalendarMonth(2026, 0))
        val weeks = calendarWeeks(jan, CalendarMonth(2026, 0))
        assertEquals(5, weeks.size)
        assertEquals(listOf(null, null, null, null, 1, 2, 3), weeks.first().map { it?.day })
        assertEquals(31, weeks.flatten().filterNotNull().size)
        // Feb 2026 starts Sunday and has 28 days: exactly four full weeks.
        val feb = calendarWeeks(calendarDailyTotals(emptyList(), CalendarMonth(2026, 1)), CalendarMonth(2026, 1))
        assertEquals(4, feb.size)
        assertEquals(28, feb.flatten().filterNotNull().size)
    }

    @Test
    fun leapYearFebruaryHas29Days() {
        val leap = calendarDailyTotals(emptyList(), CalendarMonth(2024, 1))
        val common = calendarDailyTotals(emptyList(), CalendarMonth(2026, 1))
        assertEquals(29, leap.days.size)
        assertEquals(28, common.days.size)
        assertEquals(29, calendarWeeks(leap, CalendarMonth(2024, 1)).flatten().filterNotNull().size)
    }

    @Test
    fun emptyMonthHasZeroTotalsAndNoSpend() {
        val totals = calendarDailyTotals(emptyList(), CalendarMonth(2026, 1))
        assertEquals(0L, totals.maxSpentPaise)
        assertTrue(totals.days.all { it.spentPaise == 0L })
        assertFalse(monthHasSpend(totals))
        val cells = calendarWeeks(totals, CalendarMonth(2026, 1)).flatten().filterNotNull()
        assertEquals(28, cells.size)
        assertTrue(cells.all { it.level == 0 })
        assertTrue(dueKeysForMonth(emptyList(), CalendarMonth(2026, 1)).isEmpty())
    }

    @Test
    fun monthBoundariesExcludeNeighbourMonths() {
        val febStart = startOfDay(2026, 2, 1)
        val marStart = startOfDay(2026, 3, 1)
        val txs = listOf(
            tx(1, 100, febStart - 1), // Jan 31, 23:59:59.999
            tx(2, 200, febStart), // Feb 1, 00:00
            tx(3, 300, marStart - 1), // Feb 28, 23:59:59.999
            tx(4, 400, marStart), // Mar 1, 00:00
        )
        val totals = calendarDailyTotals(txs, CalendarMonth(2026, 1))
        assertEquals(200L, totals.days[0].spentPaise)
        assertEquals(300L, totals.days[27].spentPaise)
        assertEquals(500L, totals.days.sumOf { it.spentPaise })
        assertEquals(300L, totals.maxSpentPaise)
    }

    @Test
    fun dayGroupingSumsSameDayAndExcludesIncomeTransferAndDeleted() {
        val day10 = ms(2026, 2, 10)
        val day20 = ms(2026, 2, 20)
        val txs = listOf(
            tx(1, 100, day10),
            tx(2, 50, day10 + 60_000),
            tx(3, 1_000, day10, isIncome = true),
            tx(4, 500, day10, category = "Transfer"),
            tx(5, 700, day10, paymentMethod = "TRANSFER"),
            tx(6, 300, day10, isDeleted = true),
            tx(7, 40, day20),
        )
        val totals = calendarDailyTotals(txs, CalendarMonth(2026, 1))
        assertEquals(150L, totals.days[9].spentPaise)
        assertEquals(40L, totals.days[19].spentPaise)
        assertEquals(150L, totals.maxSpentPaise)
        assertEquals(190L, totals.days.sumOf { it.spentPaise })
    }

    @Test
    fun levelThresholdsFollowCeilQuartiles() {
        val totals = DailyTotals(
            days = (1..28).map { day ->
                DailyTotal(
                    day = day,
                    spentPaise = when (day) {
                        1 -> 0L
                        2 -> 1L
                        3 -> 100L
                        4 -> 150L
                        5 -> 200L
                        6 -> 300L
                        else -> 0L
                    },
                )
            },
            maxSpentPaise = 300L,
        )
        val firstWeek = calendarWeeks(totals, CalendarMonth(2026, 1)).first()
        assertEquals(0, firstWeek[0]?.level) // no spend
        assertEquals(1, firstWeek[1]?.level) // ceil(0.01) = 1
        assertEquals(1, firstWeek[2]?.level) // ceil(1.0) = 1
        assertEquals(2, firstWeek[3]?.level) // ceil(1.5) = 2
        assertEquals(2, firstWeek[4]?.level) // ceil(2.0) = 2
        assertEquals(3, firstWeek[5]?.level) // ceil(3.0) = 3
    }

    @Test
    fun selectedDayTransactionsFiltersSortsAndExcludes() {
        val day10 = ms(2026, 2, 10)
        val txs = listOf(
            tx(1, 100, day10 + 3 * 3_600_000),
            tx(2, 200, day10 + 6 * 3_600_000),
            tx(3, 300, day10 + 1 * 3_600_000),
            tx(4, 400, ms(2026, 2, 11)),
            tx(5, 500, day10, isIncome = true),
            tx(6, 600, day10, category = "Transfer"),
            tx(7, 700, day10, paymentMethod = "TRANSFER"),
            tx(8, 800, day10, isDeleted = true),
        )
        val selected = selectedDayTransactions(txs, CalendarMonth(2026, 1), 10)
        assertEquals(listOf(2L, 1L, 3L), selected.map { it.id })
        assertEquals(listOf(4L), selectedDayTransactions(txs, CalendarMonth(2026, 1), 11).map { it.id })
        assertTrue(selectedDayTransactions(txs, CalendarMonth(2026, 1), 12).isEmpty())
        assertTrue(selectedDayTransactions(txs, CalendarMonth(2026, 1), 31).isEmpty())
    }

    @Test
    fun shiftMonthWrapsAcrossYears() {
        assertEquals(CalendarMonth(2025, 11), shiftMonth(CalendarMonth(2026, 0), -1))
        assertEquals(CalendarMonth(2027, 0), shiftMonth(CalendarMonth(2026, 11), 1))
        assertEquals(CalendarMonth(2027, 0), shiftMonth(CalendarMonth(2026, 0), 12))
        assertEquals(CalendarMonth(2024, 11), shiftMonth(CalendarMonth(2026, 0), -13))
        assertEquals(CalendarMonth(2026, 0), shiftMonth(CalendarMonth(2026, 0), 0))
    }

    @Test
    fun stealthMasksAmountsAndMerchantFallsBackToCategory() {
        assertEquals("••••", amountLabel(12_345L, stealth = true))
        assertEquals(Money.formatPaise(12_345L), amountLabel(12_345L))
        val noMerchant = tx(1, 100, ms(2026, 1, 5), category = "Groceries", merchant = "")
        assertEquals("Groceries", merchantLabel(noMerchant))
        assertEquals("Cafe", merchantLabel(noMerchant.copy(merchant = "Cafe")))
    }

    @Test
    fun dayLabelsFormatAndMask() {
        val date = LocalDate.of(2026, 1, 5) // Monday
        assertEquals("2026-01-05", dateKey(date))
        assertEquals("05/01/2026", numericDate(date))
        assertEquals("Mon · 05/01/2026 · ₹123.45 spent", dayDetailLabel(date, 12_345L))
        assertEquals("Mon · 05/01/2026 · •••• spent", dayDetailLabel(date, 12_345L, stealth = true))
        assertEquals(
            "Mon · 05/01/2026 · ₹123.45 spent · Bill due",
            dayDetailLabel(date, 12_345L, isDue = true),
        )
        assertEquals("Mon, 05/01/2026, ₹0 spent", dayCellDescription(date, 0L))
        assertEquals(
            "Mon, 05/01/2026, hidden amount, today, bill due",
            dayCellDescription(date, 12_345L, stealth = true, isToday = true, isDue = true),
        )
    }

    @Test
    fun selectedDayCellIsNullForBlanksAndOutOfRange() {
        val totals = calendarDailyTotals(emptyList(), CalendarMonth(2026, 1))
        assertNull(selectedDayCell(totals, null))
        assertNull(selectedDayCell(totals, 0))
        assertNull(selectedDayCell(totals, 29))
        assertEquals(1, selectedDayCell(totals, 1)?.day)
        assertEquals(28, selectedDayCell(totals, 28)?.day)
    }
}
