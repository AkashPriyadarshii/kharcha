package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 1:1 port of src/utils/spendingCalendar.test.mjs (5 JS tests, 5 ported), plus
 * characterization tests for branches the JS suite never reaches.
 *
 * Test names keep the JS names with `: ` replaced by ` - ` (JVM method names
 * reject ':').
 *
 * Unrepresentable JS inputs: none in the 5 tests. Notes on the helper:
 *  - `tx()` builds `new Date(year, month, day, 12)`; for the test values that is
 *    plain local noon, so `LocalDateTime.of(year, month + 1, day, 12)` is
 *    equivalent (month stays 0-based here, like JS).
 *  - `isDeleted: undefined` maps to null (falsy in JS, not deleted in Kotlin).
 *  - NaN/Infinity amountPaise/timestampMs rows are unrepresentable with Long
 *    (JS-only inputs, covered by no JS test).
 *
 * The `characterization - ...` tests below are NOT in the JS suite: every
 * expected value was recorded by running the JS oracle (node, 2026-12-20,
 * Asia/Calcutta) on the same inputs, never invented. They pin the invalid-Date
 * semantics, the year 0..99 -> 1900+year quirk, month normalization and the
 * +/-8.64e15 Date range.
 */
class SpendingCalendarTest {
    private val minJsDateMs = -8_640_000_000_000_000L
    private val maxJsDateMs = 8_640_000_000_000_000L

    private fun txAt(timestampMs: Long, amountPaise: Long) =
        SpendingCalendarTx(amountPaise = amountPaise, isIncome = false, category = "Food", timestampMs = timestampMs)

    private fun noon(year: Int, month0: Int, day: Int): Long =
        LocalDateTime.of(year, month0 + 1, day, 12, 0)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun tx(
        day: Int,
        amountPaise: Long,
        isIncome: Boolean = false,
        category: String = "Food",
        isDeleted: Boolean? = null,
        paymentMethod: String? = null,
        year: Int = 2026,
        month: Int = 11,
    ) = SpendingCalendarTx(
        amountPaise = amountPaise,
        isIncome = isIncome,
        category = category,
        timestampMs = LocalDateTime.of(year, month + 1, day, 12, 0)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        isDeleted = isDeleted,
        paymentMethod = paymentMethod,
    )

    @Test
    fun `spendingCalendar - totals per day in local month`() {
        val r = SpendingCalendar.computeDailyTotals(listOf(tx(3, 10000L), tx(3, 5000L), tx(5, 20000L)), 2026, 11)
        assertEquals(31, r.days.size)
        assertEquals(DailyTotal(3, 15000L), r.days[2])
        assertEquals(DailyTotal(5, 20000L), r.days[4])
        assertEquals(DailyTotal(1, 0L), r.days[0])
        assertEquals(20000L, r.maxSpentPaise)
    }

    @Test
    fun `spendingCalendar - excludes income, Transfer, deleted, and other months`() {
        val r = SpendingCalendar.computeDailyTotals(
            listOf(
                tx(3, 10000L),
                tx(3, 99900L, isIncome = true),
                tx(3, 88800L, category = "Transfer"),
                tx(3, 77700L, isDeleted = true),
                tx(3, 66600L, year = 2026, month = 10),
                tx(3, 55500L, year = 2025, month = 11),
            ),
            2026,
            11,
        )
        assertEquals(10000L, r.days[2].spentPaise)
        assertEquals(10000L, r.maxSpentPaise)
    }

    @Test
    fun `spendingCalendar - TRANSFER paymentMethod excluded even when category is Other (legacy rows)`() {
        val r = SpendingCalendar.computeDailyTotals(
            listOf(tx(3, 10000L), tx(3, 88800L, category = "Other", paymentMethod = "TRANSFER")),
            2026,
            11,
        )
        assertEquals(10000L, r.days[2].spentPaise)
        assertEquals(10000L, r.maxSpentPaise)
    }

    @Test
    fun `spendingCalendar - leap Feb length 29, non-leap 28`() {
        assertEquals(29, SpendingCalendar.computeDailyTotals(emptyList(), 2024, 1).days.size)
        assertEquals(28, SpendingCalendar.computeDailyTotals(emptyList(), 2026, 1).days.size)
        assertEquals(0L, SpendingCalendar.computeDailyTotals(emptyList(), 2026, 11).maxSpentPaise)
    }

    @Test
    fun `spendingCalendar - intensity boundaries`() {
        assertEquals(0, SpendingCalendar.spendIntensity(0L, 10000L))
        assertEquals(0, SpendingCalendar.spendIntensity(5000L, 0L))
        assertEquals(0, SpendingCalendar.spendIntensity(0L, 0L))
        assertEquals(1, SpendingCalendar.spendIntensity(1L, 10000L))
        assertEquals(1, SpendingCalendar.spendIntensity(3333L, 10000L))
        assertEquals(2, SpendingCalendar.spendIntensity(3334L, 10000L))
        assertEquals(2, SpendingCalendar.spendIntensity(6666L, 10000L))
        assertEquals(3, SpendingCalendar.spendIntensity(6667L, 10000L))
        assertEquals(3, SpendingCalendar.spendIntensity(10000L, 10000L))
    }

    @Test
    fun `characterization - year 0-99 maps to 1900+year`() {
        val y0 = SpendingCalendar.computeDailyTotals(listOf(txAt(noon(1900, 0, 15), 321L)), 0, 0)
        assertEquals(31, y0.days.size)
        assertEquals(321L, y0.days[14].spentPaise)
        assertEquals(321L, y0.maxSpentPaise)
        assertEquals(31, SpendingCalendar.computeDailyTotals(emptyList(), 99, 11).days.size)
        val y50 = SpendingCalendar.computeDailyTotals(listOf(txAt(noon(1950, 0, 10), 888L)), 50, 0)
        assertEquals(888L, y50.days[9].spentPaise)
    }

    @Test
    fun `characterization - month overflow normalizes`() {
        val m12 = SpendingCalendar.computeDailyTotals(listOf(txAt(noon(2027, 0, 10), 777L)), 2026, 12)
        assertEquals(31, m12.days.size)
        assertEquals(777L, m12.days[9].spentPaise)
        val mNeg1 = SpendingCalendar.computeDailyTotals(listOf(txAt(noon(2025, 11, 15), 999L)), 2026, -1)
        assertEquals(31, mNeg1.days.size)
        assertEquals(999L, mNeg1.days[14].spentPaise)
        // 2026-13 months = December 2024.
        val mNeg13 = SpendingCalendar.computeDailyTotals(listOf(txAt(noon(2024, 11, 15), 654L)), 2026, -13)
        assertEquals(31, mNeg13.days.size)
        assertEquals(654L, mNeg13.days[14].spentPaise)
        assertEquals(0, SpendingCalendar.computeDailyTotals(emptyList(), 2026, Int.MAX_VALUE).days.size)
        assertEquals(0, SpendingCalendar.computeDailyTotals(emptyList(), Int.MAX_VALUE, 0).days.size)
        assertEquals(0, SpendingCalendar.computeDailyTotals(emptyList(), Int.MIN_VALUE, 0).days.size)
    }

    @Test
    fun `characterization - month window is start-inclusive end-exclusive`() {
        val zone = ZoneId.systemDefault()
        val start = LocalDate.of(2026, 12, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = LocalDate.of(2027, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val r = SpendingCalendar.computeDailyTotals(
            listOf(txAt(start - 1, 111L), txAt(start, 222L), txAt(end - 1, 333L), txAt(end, 444L)),
            2026,
            11,
        )
        assertEquals(31, r.days.size)
        assertEquals(222L, r.days[0].spentPaise)
        assertEquals(333L, r.days[30].spentPaise)
        assertEquals(333L, r.maxSpentPaise)
    }

    @Test
    fun `characterization - JS Date range and invalid Date`() {
        // Sep 275760 ends past the max Date: daysInMonth is Invalid -> empty days, rows skipped.
        val sep = SpendingCalendar.computeDailyTotals(listOf(txAt(noon(275760, 8, 5), 555L)), 275760, 8)
        assertEquals(0, sep.days.size)
        assertEquals(0L, sep.maxSpentPaise)
        // Upper range bound still filters: MAX_DATE is past Sep 1 275760, so Aug 275760 skips it.
        val aug = SpendingCalendar.computeDailyTotals(listOf(txAt(maxJsDateMs, 556L)), 275760, 7)
        assertEquals(31, aug.days.size)
        assertEquals(0L, aug.maxSpentPaise)
        assertEquals(0, SpendingCalendar.computeDailyTotals(listOf(txAt(maxJsDateMs, 557L)), 275760, 8).days.size)
        assertEquals(0, SpendingCalendar.computeDailyTotals(emptyList(), 275761, 0).days.size)
        // April -271821 has 30 days; its start is Invalid (min Date is Apr 20), so it does not
        // filter, and MIN_DATE is still counted. Max/sum asserted: the day cell depends on the zone.
        val apr = SpendingCalendar.computeDailyTotals(listOf(txAt(minJsDateMs, 100L)), -271821, 3)
        assertEquals(30, apr.days.size)
        assertEquals(100L, apr.maxSpentPaise)
        assertEquals(100L, apr.days.sumOf { it.spentPaise })
        assertEquals(666L, SpendingCalendar.computeDailyTotals(listOf(txAt(noon(-271821, 3, 25), 666L)), -271821, 3).days[24].spentPaise)
        assertEquals(31, SpendingCalendar.computeDailyTotals(emptyList(), -271821, 4).days.size)
        // Timestamps outside the representable Date range are Invalid -> skipped.
        val invalid = SpendingCalendar.computeDailyTotals(listOf(txAt(minJsDateMs - 1, 999L), txAt(maxJsDateMs + 1, 999L)), 2026, 11)
        assertEquals(31, invalid.days.size)
        assertEquals(0L, invalid.maxSpentPaise)
    }

    @Test
    fun `characterization - raw compares and non-positive amounts`() {
        val r = SpendingCalendar.computeDailyTotals(
            listOf(
                tx(2, 101L, category = "Transfer "), // trailing space is not trimmed
                tx(3, 102L, category = "transfer"),
                tx(4, 103L, paymentMethod = "transfer"),
                tx(5, 104L, isDeleted = false),
                tx(6, 0L),
                tx(7, -500L),
            ),
            2026,
            11,
        )
        assertEquals(104L, r.maxSpentPaise)
        assertEquals(listOf(101L, 102L, 103L, 104L), (1..4).map { r.days[it].spentPaise })
        assertEquals(0L, r.days[5].spentPaise)
        assertEquals(0L, r.days[6].spentPaise)
    }
}
