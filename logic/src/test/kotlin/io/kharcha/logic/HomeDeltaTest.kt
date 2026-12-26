package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * 1:1 port of `src/utils/homeDelta.test.mjs` (12 JS tests -> 12 @Test).
 *
 * Excluded JS cases (unrepresentable in the typed Kotlin API):
 *  - "forecast counted-spend rules" rows with `amountPaise` = `Number.NaN` and
 *    `Number.POSITIVE_INFINITY`: [HomeDeltaTx.amountPaise] is a Long, which is
 *    always finite. Every other row and both assertions are ported unchanged.
 *  - "invalid nowMs returns null" cases `Number.NaN`, +/-Infinity, `1.5`,
 *    `undefined`, `'2026-06-15'`: nowMs is a Long (no NaN/Infinity/fraction,
 *    no non-number types). The representable `MAX + 1` (2^53) case is ported.
 *
 * Divergence ledger (not exercised by the JS suite):
 *  - A Long nowMs outside the JS Date range (+/-8.64e15 ms) returns null like
 *    JS's Invalid Date; the JS suite only covers 2^53, not that boundary.
 *  - `timestampMs` = NaN/Infinity rows are unrepresentable (Long), so
 *    `isCountedSpend`'s timestamp finiteness check always holds.
 *  - Sums saturate at the Long range instead of keeping a JS double.
 */
class HomeDeltaTest {
    private fun at(y: Int, m0: Int, day: Int, h: Int = 12, min: Int = 0, s: Int = 0, ms: Int = 0): Long =
        LocalDate.of(y, 1, 1)
            .plusMonths(m0.toLong())
            .plusDays((day - 1).toLong())
            .atTime(h, min, s, ms * 1_000_000)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    private fun tx(timestampMs: Long, amountPaise: Long): HomeDeltaTx =
        HomeDeltaTx(
            amountPaise = amountPaise,
            isIncome = false,
            category = "Food",
            paymentMethod = "UPI",
            isDeleted = false,
            timestampMs = timestampMs,
        )

    private fun result(current: Long, last: Long, delta: Long, hasLast: Boolean) =
        HomeDeltaResult(current, last, delta, hasLast)

    @Test
    fun `basic delta compares this month to date with last month same point`() {
        val now = at(2026, 5, 15, 12)
        val r = HomeDelta.samePointLastMonthDelta(
            listOf(
                tx(at(2026, 5, 10, 9), 10_000), // current month
                tx(at(2026, 5, 15, 11), 5_000), // current, before now
                tx(at(2026, 5, 15, 13), 7_777), // future today -> excluded
                tx(at(2026, 5, 16, 9), 8_888), // future this month -> excluded
                tx(at(2026, 4, 10, 9), 4_000), // last month, before same point
                tx(at(2026, 4, 15, 11), 1_000), // last month, before same point
                tx(at(2026, 4, 15, 13), 9_999), // last month, after same point -> excluded
                tx(at(2026, 4, 16, 9), 6_666), // last month, after same point -> excluded
                tx(at(2026, 3, 20, 9), 5_555), // two months ago -> excluded from both
            ),
            now,
        )
        assertEquals(result(15_000, 5_000, 10_000, true), r)
    }

    @Test
    fun `spending less than same point last month gives a negative delta`() {
        val now = at(2026, 5, 15, 12)
        val r = HomeDelta.samePointLastMonthDelta(
            listOf(tx(at(2026, 5, 3, 9), 2_000), tx(at(2026, 4, 3, 9), 9_000)),
            now,
        )
        assertEquals(result(2_000, 9_000, -7_000, true), r)
    }

    @Test
    fun `no counted rows last month hides the delta`() {
        val now = at(2026, 5, 15, 12)
        assertEquals(result(2_000, 0, 2_000, false), HomeDelta.samePointLastMonthDelta(listOf(tx(at(2026, 5, 3, 9), 2_000)), now))
        assertEquals(result(0, 0, 0, false), HomeDelta.samePointLastMonthDelta(emptyList(), now))
    }

    @Test
    fun `window boundaries are inclusive at month start, now, and the same point`() {
        val now = at(2026, 5, 15, 12)
        val r = HomeDelta.samePointLastMonthDelta(
            listOf(
                tx(at(2026, 5, 1, 0), 100), // exactly this month start
                tx(now, 200), // exactly now
                tx(at(2026, 4, 1, 0), 300), // exactly last month start
                tx(at(2026, 4, 15, 12), 400), // exactly the same point last month
                tx(at(2026, 4, 15, 12, 0, 0, 1), 999), // 1ms after the same point -> excluded
            ),
            now,
        )
        assertEquals(result(300, 700, -400, true), r)
    }

    @Test
    fun `Mar 31 clamps to the full last month ending Feb 28 (2026)`() {
        val now = at(2026, 2, 31, 12)
        val r = HomeDelta.samePointLastMonthDelta(
            listOf(
                tx(at(2026, 2, 30, 9), 1_000), // current month
                tx(at(2026, 1, 27, 9), 2_000), // last month
                tx(at(2026, 1, 28, 23), 3_000), // Feb 28 late evening: still last month (clamped end)
                tx(at(2026, 2, 1, 0), 4_000), // 1 Mar belongs to current month, never last
            ),
            now,
        )
        assertEquals(result(5_000, 5_000, 0, true), r)
    }

    @Test
    fun `Mar 30 also clamps to end of Feb 28, not Feb 28 noon`() {
        val now = at(2026, 2, 30, 12)
        val r = HomeDelta.samePointLastMonthDelta(
            listOf(tx(at(2026, 2, 5, 9), 500), tx(at(2026, 1, 28, 23), 700), tx(at(2026, 1, 28, 11), 300)),
            now,
        )
        assertEquals(result(500, 1_000, -500, true), r)
    }

    @Test
    fun `Feb 28 same point excludes Jan 29 through 31 rows including Jan 31`() {
        val now = at(2026, 1, 28, 12)
        val r = HomeDelta.samePointLastMonthDelta(
            listOf(
                tx(at(2026, 1, 10, 9), 1_000), // current month
                tx(at(2026, 0, 27, 9), 2_000), // last month, before same point
                tx(at(2026, 0, 28, 11), 3_000), // last month, before same point
                tx(at(2026, 0, 28, 13), 9_999), // after same point -> excluded
                tx(at(2026, 0, 31, 9), 8_888), // Jan 31 -> after same point -> excluded
            ),
            now,
        )
        assertEquals(result(1_000, 5_000, -4_000, true), r)
    }

    @Test
    fun `Jan 31 compares with Dec 31 same point (31-to-31, no clamp)`() {
        val now = at(2026, 0, 31, 12)
        val r = HomeDelta.samePointLastMonthDelta(
            listOf(
                tx(at(2026, 0, 31, 11), 1_000), // current, before now
                tx(at(2025, 11, 31, 11), 2_000), // last month same point, before
                tx(at(2025, 11, 31, 13), 9_999), // after same point -> excluded
            ),
            now,
        )
        assertEquals(result(1_000, 2_000, -1_000, true), r)
    }

    @Test
    fun `leap-year Feb 29 is the clamp end for Mar 31 2024, and Feb 29 same point is Jan 29`() {
        val mar31 = at(2024, 2, 31, 12)
        assertEquals(
            result(1_000, 400, 600, true),
            HomeDelta.samePointLastMonthDelta(
                listOf(tx(at(2024, 2, 2, 9), 100), tx(at(2024, 1, 29, 23), 400), tx(at(2024, 2, 1, 0), 900)),
                mar31,
            ),
        )
        val feb29 = at(2024, 1, 29, 12)
        assertEquals(
            result(100, 200, -100, true),
            HomeDelta.samePointLastMonthDelta(
                listOf(tx(at(2024, 1, 29, 11), 100), tx(at(2024, 0, 29, 11), 200), tx(at(2024, 0, 30, 9), 999)),
                feb29,
            ),
        )
    }

    @Test
    fun `January compares with December of the previous year`() {
        val now = at(2026, 0, 15, 12)
        val r = HomeDelta.samePointLastMonthDelta(
            listOf(
                tx(at(2026, 0, 14, 9), 1_000),
                tx(at(2025, 11, 14, 9), 2_500),
                tx(at(2025, 11, 16, 9), 9_999), // after Dec 15 same point -> excluded
            ),
            now,
        )
        assertEquals(result(1_000, 2_500, -1_500, true), r)
    }

    @Test
    fun `forecast counted-spend rules exclude transfer, deleted, income and bad amounts`() {
        val now = at(2026, 5, 15, 12)
        // JS rows with amountPaise NaN / +Infinity are unrepresentable with a Long API.
        val excluded = listOf(
            tx(at(2026, 4, 10, 9), 10_000).copy(category = "Transfer"),
            tx(at(2026, 4, 10, 9), 10_000).copy(paymentMethod = "TRANSFER"),
            tx(at(2026, 4, 10, 9), 10_000).copy(isDeleted = true),
            tx(at(2026, 4, 10, 9), 10_000).copy(isIncome = true),
            tx(at(2026, 4, 10, 9), 0),
            tx(at(2026, 4, 10, 9), -500),
            tx(at(2026, 5, 10, 9), 10_000).copy(category = "Transfer"),
            tx(at(2026, 5, 10, 9), 10_000).copy(isDeleted = true),
            tx(at(2026, 5, 10, 9), 10_000).copy(isIncome = true),
        )
        // Only-excluded last-month rows must not flip hasLastMonth on.
        assertEquals(result(0, 0, 0, false), HomeDelta.samePointLastMonthDelta(excluded, now))
        assertEquals(
            result(700, 300, 400, true),
            HomeDelta.samePointLastMonthDelta(
                excluded + listOf(tx(at(2026, 5, 10, 9), 700), tx(at(2026, 4, 10, 9), 300)),
                now,
            ),
        )
    }

    @Test
    fun `invalid nowMs returns null, never a fabricated comparison`() {
        val rows = listOf(tx(at(2026, 5, 10, 9), 100))
        // JS also checks NaN, +/-Infinity, 1.5, undefined and '2026-06-15' - unrepresentable with Long nowMs.
        assertNull(HomeDelta.samePointLastMonthDelta(rows, 9_007_199_254_740_992L)) // MAX_SAFE_INTEGER + 1
    }
}
