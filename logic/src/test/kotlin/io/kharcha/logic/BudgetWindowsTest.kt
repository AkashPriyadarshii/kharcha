package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class BudgetWindowsTest {
    private val max = 9007199254740991L
    private fun at(y: Int, m: Int, day: Int, h: Int = 12, min: Int = 0, s: Int = 0, ms: Int = 0): Long =
        LocalDateTime.of(y, m + 1, day, h, min, s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() + ms

    private fun dayStart(y: Int, m0: Int, day: Int): Long =
        LocalDateTime.of(y, m0 + 1, day, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun cycleStartDay1IsCalendarMonth() {
        assertEquals(BudgetWindow(dayStart(2026, 2, 1), dayStart(2026, 3, 1)), BudgetWindows.budgetWindowFor(at(2026, 2, 15), 1))
        assertEquals(BudgetWindow(dayStart(2026, 11, 1), dayStart(2027, 0, 1)), BudgetWindows.budgetWindowFor(at(2026, 11, 15), 1))
    }

    @Test fun startDay15Before15thBelongsToPreviousMonthWindow() {
        assertEquals(BudgetWindow(dayStart(2026, 1, 15), dayStart(2026, 2, 15)), BudgetWindows.budgetWindowFor(at(2026, 2, 10), 15))
        assertEquals(BudgetWindow(dayStart(2025, 11, 15), dayStart(2026, 0, 15)), BudgetWindows.budgetWindowFor(at(2026, 0, 10), 15))
    }

    @Test fun onOrAfterCycleDayBelongsToWindowStartingThatDay() {
        assertEquals(BudgetWindow(dayStart(2026, 2, 15), dayStart(2026, 3, 15)), BudgetWindows.budgetWindowFor(at(2026, 2, 20), 15))
    }

    @Test fun exactlyAtStartBelongsToNewWindow1msBeforePrevious() {
        val start = dayStart(2026, 2, 15)
        assertEquals(BudgetWindow(start, dayStart(2026, 3, 15)), BudgetWindows.budgetWindowFor(start, 15))
        assertEquals(BudgetWindow(dayStart(2026, 1, 15), start), BudgetWindows.budgetWindowFor(start - 1, 15))
    }

    @Test fun cycleStartDay28WorksIn28DayFebruary() {
        assertEquals(BudgetWindow(dayStart(2026, 0, 28), dayStart(2026, 1, 28)), BudgetWindows.budgetWindowFor(at(2026, 1, 27), 28))
        assertEquals(BudgetWindow(dayStart(2026, 1, 28), dayStart(2026, 2, 28)), BudgetWindows.budgetWindowFor(at(2026, 1, 28), 28))
    }

    // EXCLUDED sub-cases (Long/Int API): fractional/NaN/Infinity/undefined/string cycleStartDay & nowMs.
    @Test fun invalidCycleStartDayOrNowMsReturnsNull() {
        val now = at(2026, 2, 15)
        for (bad in listOf(0, 29, -1, 31)) assertNull(BudgetWindows.budgetWindowFor(now, bad))
        assertNull(BudgetWindows.budgetWindowFor(max + 1, 15))
    }

    @Test fun pctFlooredFloorsAndMayExceed100() {
        assertEquals(BudgetUsage(99L, false, true), BudgetWindows.budgetUsage(9960L, 10000L, 0L, 10000L))
        assertEquals(BudgetUsage(0L, false, false), BudgetWindows.budgetUsage(0L, 10000L, 0L, 10000L))
        assertEquals(BudgetUsage(150L, true, true), BudgetWindows.budgetUsage(15000L, 10000L, 0L, 10000L))
    }

    @Test fun overOnlyWhenSpentGreaterThanLimit() {
        assertEquals(BudgetUsage(100L, false, false), BudgetWindows.budgetUsage(10000L, 10000L, 9000L, 10000L))
        assertEquals(BudgetUsage(100L, true, false), BudgetWindows.budgetUsage(10001L, 10000L, 9000L, 10000L))
        assertEquals(BudgetUsage(99L, false, false), BudgetWindows.budgetUsage(9999L, 10000L, 9000L, 10000L))
    }

    @Test fun warnAt80PctUsedWhileUnder80PctElapsedExactEdges() {
        assertEquals(BudgetUsage(80L, false, true), BudgetWindows.budgetUsage(8000L, 10000L, 7900L, 10000L))
        assertEquals(BudgetUsage(80L, false, false), BudgetWindows.budgetUsage(8000L, 10000L, 8000L, 10000L))
        assertEquals(BudgetUsage(80L, false, true), BudgetWindows.budgetUsage(8000L, 10000L, 7999L, 10000L))
        assertEquals(BudgetUsage(79L, false, false), BudgetWindows.budgetUsage(7999L, 10000L, 0L, 10000L))
        assertEquals(BudgetUsage(79L, false, false), BudgetWindows.budgetUsage(7999L, 10000L, 7999L, 10000L))
        assertEquals(BudgetUsage(80L, false, true), BudgetWindows.budgetUsage(8001L, 10000L, 0L, 10000L))
    }

    @Test fun elapsedClampedToWindow() {
        assertEquals(BudgetUsage(80L, false, true), BudgetWindows.budgetUsage(8000L, 10000L, -1L, 10000L))
        assertEquals(BudgetUsage(80L, false, true), BudgetWindows.budgetUsage(8000L, 10000L, -999999L, 10000L))
        assertEquals(BudgetUsage(80L, false, false), BudgetWindows.budgetUsage(8000L, 10000L, 10001L, 10000L))
        assertEquals(BudgetUsage(80L, false, false), BudgetWindows.budgetUsage(8000L, 10000L, 10000L, 10000L))
    }

    @Test fun zeroLimitIsRealReadingNotNull() {
        assertEquals(BudgetUsage(100L, true, false), BudgetWindows.budgetUsage(500L, 0L, 0L, 10000L))
        assertEquals(BudgetUsage(100L, true, false), BudgetWindows.budgetUsage(1L, 0L, 5000L, 10000L))
        assertEquals(BudgetUsage(100L, true, false), BudgetWindows.budgetUsage(50000L, 0L, 10000L, 10000L))
        assertEquals(BudgetUsage(0L, false, false), BudgetWindows.budgetUsage(0L, 0L, 0L, 10000L))
        assertEquals(BudgetUsage(0L, false, false), BudgetWindows.budgetUsage(0L, 0L, 10000L, 10000L))
        assertNull(BudgetWindows.budgetUsage(500L, 0L, 0L, 0L))
        assertNull(BudgetWindows.budgetUsage(-1L, 0L, 0L, 10000L))
        assertNull(BudgetWindows.budgetUsage(0L, -5L, 0L, 10000L))
    }

    // EXCLUDED sub-cases: fractional/NaN/Infinity/undefined inputs (Long API); MAX+1 kept.
    @Test fun invalidInputsReturnNull() {
        for (badLimit in listOf(-1L, max + 1)) assertNull(BudgetWindows.budgetUsage(5000L, badLimit, 0L, 10000L))
        for (badSpent in listOf(-1L, max + 1)) assertNull(BudgetWindows.budgetUsage(badSpent, 10000L, 0L, 10000L))
        for (badWindow in listOf(0L, -100L)) assertNull(BudgetWindows.budgetUsage(5000L, 10000L, 0L, badWindow))
        assertNull(BudgetWindows.budgetUsage(5000L, 10000L, max + 1, 10000L))
    }

    @Test fun bigIntCrossMultiplicationExactAtMaxSafeBoundaries() {
        assertEquals(BudgetUsage(80L, false, true), BudgetWindows.budgetUsage(7205759403792793L, max, 0L, 100L))
        assertEquals(BudgetUsage(79L, false, false), BudgetWindows.budgetUsage(7205759403792792L, max, 0L, 100L))
        assertEquals(BudgetUsage(100L, false, true), BudgetWindows.budgetUsage(max, max, 0L, 100L))
        assertEquals(BudgetUsage(80L, false, true), BudgetWindows.budgetUsage(8000L, 10000L, 7205759403792792L, max))
        assertEquals(BudgetUsage(80L, false, false), BudgetWindows.budgetUsage(8000L, 10000L, 7205759403792793L, max))
    }
}
