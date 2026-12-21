package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Port of `src/utils/paydayProjection.test.mjs` (21 JS tests -> 21 @Test).
 *
 * Ledger of unrepresentable JS sub-cases (Long/enum API, PORTING_RULES §1):
 *  - `derivedTotalPaise`: NaN, 1.5 and the string '500000' are not Longs;
 *    `undefined` is the same as Kotlin null (kept).
 *  - `nowMs`: NaN, +/-Infinity and 1.5 are not Longs; `undefined` is null (kept).
 *  - commitment `cadence: 'Daily'` is not a [BillCadence]; null stands in for an
 *    invalid cadence.
 *  - commitment `nextDueMs: NaN` is not a Long; null stands in for an invalid
 *    anchor (any non-positive anchor is equally rejected).
 *  - income event `amountPaise: 1.5` is not a Long; -1L covers the same
 *    invalid-amount branch and `atMs: NaN` is null (kept).
 *  - `totalPayments: undefined` conflates with Kotlin null (JS treats null as
 *    open-ended and undefined as invalid).
 * Every assertion from the JS tests is preserved; only these value spellings
 * are substituted.
 */
class PaydayProjectionTest {
    // JS `at(y, m, day, ...)` uses 0-based months; m stays 0-based here.
    private fun at(
        y: Int,
        m: Int,
        day: Int,
        hour: Int = 12,
        minute: Int = 0,
        second: Int = 0,
        ms: Int = 0,
    ): Long = LocalDateTime.of(y, m + 1, day, hour, minute, second, ms * 1_000_000)
        .atZone(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()

    // Feb 10 2026, noon local. February 2026 has 28 days.
    private val now = at(2026, 1, 10)
    private val derived = 500_000L
    private val maxSafe = JsCompat.MAX_SAFE_LONG

    private fun commitment(
        amountPaise: Long? = 10_000L,
        cadence: BillCadence? = BillCadence.MONTHLY,
        nextDueMs: Long? = at(2026, 1, 20),
        lastPaidMs: Long? = null,
        paymentsMade: Long? = 0,
        totalPayments: Long? = null,
    ): PaydayCommitmentLike = PaydayCommitmentLike(
        amountPaise = amountPaise,
        cadence = cadence,
        nextDueMs = nextDueMs,
        lastPaidMs = lastPaidMs,
        paymentsMade = paymentsMade,
        totalPayments = totalPayments,
    )

    @Test
    fun `single monthly due later this month subtracts from the derived total`() {
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = listOf(commitment()),
            nowMs = now,
        )
        assertEquals(
            PaydayProjection(
                projectedPaise = derived - 10_000,
                duesPaise = 10_000,
                incomePaise = 0,
                partial = false,
                occurrenceCount = 1,
            ),
            result,
        )
    }

    @Test
    fun `due yesterday (past) is excluded`() {
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = listOf(commitment(nextDueMs = at(2026, 1, 9))),
            nowMs = now,
        )
        assertEquals(
            PaydayProjection(
                projectedPaise = derived,
                duesPaise = 0,
                incomePaise = 0,
                partial = false,
                occurrenceCount = 0,
            ),
            result,
        )
    }

    @Test
    fun `due exactly at nowMs is excluded, due at nowMs + 1 is included`() {
        val atNow = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = listOf(commitment(nextDueMs = now)),
            nowMs = now,
        )!!
        assertEquals(0L, atNow.duesPaise)
        assertEquals(0L, atNow.occurrenceCount)

        val justAfter = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = listOf(commitment(nextDueMs = now + 1)),
            nowMs = now,
        )!!
        assertEquals(10_000L, justAfter.duesPaise)
        assertEquals(1L, justAfter.occurrenceCount)
    }

    @Test
    fun `due on the 1st of next month is excluded`() {
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = listOf(commitment(nextDueMs = at(2026, 2, 1, 0))),
            nowMs = now,
        )!!
        assertEquals(0L, result.duesPaise)
        assertEquals(0L, result.occurrenceCount)
        assertEquals(derived, result.projectedPaise)
    }

    @Test
    fun `due at the last millisecond of this month is included`() {
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = listOf(commitment(nextDueMs = at(2026, 1, 28, 23, 59, 59, 999))),
            nowMs = now,
        )!!
        assertEquals(10_000L, result.duesPaise)
        assertEquals(1L, result.occurrenceCount)
    }

    @Test
    fun `Feb monthly clamp - Jan31 anchor occurrence lands on Feb28 and counts in Feb`() {
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = listOf(commitment(nextDueMs = at(2026, 0, 31))),
            nowMs = now,
        )!!
        assertEquals(10_000L, result.duesPaise)
        assertEquals(1L, result.occurrenceCount)
    }

    @Test
    fun `weekly cadence counts every occurrence inside the month`() {
        // Feb 11, 18, 25 are after NOW (Feb 10 noon); Mar 4 is outside.
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = listOf(commitment(cadence = BillCadence.WEEKLY, nextDueMs = at(2026, 1, 11))),
            nowMs = now,
        )!!
        assertEquals(30_000L, result.duesPaise)
        assertEquals(3L, result.occurrenceCount)
        assertEquals(derived - 30_000, result.projectedPaise)
    }

    @Test
    fun `restored weekly bill anchored 2017 still finds March 2026 occurrences`() {
        // Anchored Sun Jan 1 2017 noon; Mar 22 & 29 2026 are Sundays after Mar 20.
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = listOf(commitment(cadence = BillCadence.WEEKLY, nextDueMs = at(2017, 0, 1))),
            nowMs = at(2026, 2, 20),
        )!!
        assertEquals(2L, result.occurrenceCount)
        assertEquals(20_000L, result.duesPaise)
        assertEquals(derived - 20_000, result.projectedPaise)
        assertEquals(false, result.partial)
    }

    @Test
    fun `yearly due later this month counts once`() {
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = listOf(commitment(cadence = BillCadence.YEARLY, nextDueMs = at(2025, 1, 20))),
            nowMs = now,
        )!!
        assertEquals(10_000L, result.duesPaise)
        assertEquals(1L, result.occurrenceCount)
    }

    @Test
    fun `ended commitment contributes zero and is not partial`() {
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = listOf(commitment(paymentsMade = 3L, totalPayments = 3L)),
            nowMs = now,
        )
        assertEquals(
            PaydayProjection(
                projectedPaise = derived,
                duesPaise = 0,
                incomePaise = 0,
                partial = false,
                occurrenceCount = 0,
            ),
            result,
        )
    }

    @Test
    fun `income inside the window counts - at-past nowMs and next month do not`() {
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = emptyList(),
            nowMs = now,
            incomeEvents = listOf(
                PaydayIncomeEvent(5_000, at(2026, 1, 20)),
                PaydayIncomeEvent(7_000, now),
                PaydayIncomeEvent(9_000, now - 1),
                PaydayIncomeEvent(11_000, at(2026, 2, 1, 0)),
                PaydayIncomeEvent(13_000, at(2026, 2, 15)),
            ),
        )
        assertEquals(
            PaydayProjection(
                projectedPaise = derived + 5_000,
                duesPaise = 0,
                incomePaise = 5_000,
                partial = false,
                occurrenceCount = 0,
            ),
            result,
        )
    }

    @Test
    fun `invalid commitments are skipped and flag partial - valid ones still count`() {
        // JS used cadence 'Daily' and nextDueMs NaN; null stands in (see ledger).
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = listOf(
                commitment(),
                commitment(amountPaise = 0),
                commitment(cadence = null),
                commitment(nextDueMs = null),
            ),
            nowMs = now,
        )!!
        assertEquals(10_000L, result.duesPaise)
        assertEquals(1L, result.occurrenceCount)
        assertEquals(true, result.partial)
    }

    @Test
    fun `invalid income events are skipped and flag partial - valid ones still count`() {
        // JS also had amountPaise 1.5 (not a Long); -1L covers the same
        // invalid-amount branch, and atMs NaN is null (see ledger).
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = emptyList(),
            nowMs = now,
            incomeEvents = listOf(
                PaydayIncomeEvent(5_000, at(2026, 1, 20)),
                PaydayIncomeEvent(0, at(2026, 1, 20)),
                PaydayIncomeEvent(2_500, null),
                PaydayIncomeEvent(-1L, at(2026, 1, 21)),
            ),
        )!!
        assertEquals(5_000L, result.incomePaise)
        assertEquals(true, result.partial)
        assertEquals(derived + 5_000, result.projectedPaise)
    }

    @Test
    fun `derived null or non-safe-integer returns null (no fabricated projection)`() {
        // JS also looped NaN, 1.5 and '500000' (not Longs); undefined is null here.
        for (derivedTotalPaise in listOf(null, 9_007_199_254_740_992L)) {
            assertNull(
                projectMonthEndBalance(
                    derivedTotalPaise = derivedTotalPaise,
                    commitments = emptyList(),
                    nowMs = now,
                ),
            )
        }
    }

    @Test
    fun `invalid nowMs returns null`() {
        // JS also looped NaN, Infinity, -Infinity and 1.5 (not Longs); undefined is null here.
        // MAX_SAFE is a safe integer but outside the JS Date range (+/-8.64e15 ms):
        // the JS oracle returns null (Invalid Date) and jsNextMonthStartMs's guard matches.
        for (nowMs in listOf<Long?>(null, JsCompat.MAX_SAFE_LONG)) {
            assertNull(
                projectMonthEndBalance(
                    derivedTotalPaise = derived,
                    commitments = emptyList(),
                    nowMs = nowMs,
                ),
            )
        }
    }

    @Test
    fun `non-array commitments returns null`() {
        assertNull(
            projectMonthEndBalance(
                derivedTotalPaise = derived,
                commitments = null,
                nowMs = now,
            ),
        )
    }

    @Test
    fun `empty commitments and no income - projected equals derived, not partial`() {
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = emptyList(),
            nowMs = now,
        )
        assertEquals(
            PaydayProjection(
                projectedPaise = derived,
                duesPaise = 0,
                incomePaise = 0,
                partial = false,
                occurrenceCount = 0,
            ),
            result,
        )
    }

    @Test
    fun `dues exceeding the derived total project negative (never clamped)`() {
        val result = projectMonthEndBalance(
            derivedTotalPaise = 1_000,
            commitments = listOf(commitment()),
            nowMs = now,
        )!!
        assertEquals(1_000L - 10_000L, result.projectedPaise)
    }

    @Test
    fun `overflow in dues returns null`() {
        val result = projectMonthEndBalance(
            derivedTotalPaise = 0,
            commitments = listOf(
                commitment(
                    amountPaise = maxSafe,
                    cadence = BillCadence.WEEKLY,
                    nextDueMs = at(2026, 1, 11),
                ),
            ),
            nowMs = now,
        )
        assertNull(result)
    }

    @Test
    fun `overflow in the projected total returns null`() {
        val result = projectMonthEndBalance(
            derivedTotalPaise = maxSafe,
            commitments = emptyList(),
            nowMs = now,
            incomeEvents = listOf(PaydayIncomeEvent(maxSafe, at(2026, 1, 20))),
        )
        assertNull(result)
    }

    @Test
    fun `frozen inputs are never mutated`() {
        // Kotlin inputs are immutable data classes; the JS assertions are kept.
        val c = commitment()
        val income = PaydayIncomeEvent(5_000, at(2026, 1, 21))
        val result = projectMonthEndBalance(
            derivedTotalPaise = derived,
            commitments = listOf(c),
            nowMs = now,
            incomeEvents = listOf(income),
        )!!
        assertEquals(derived - 10_000 + 5_000, result.projectedPaise)
        assertEquals(at(2026, 1, 20), c.nextDueMs)
    }
}
