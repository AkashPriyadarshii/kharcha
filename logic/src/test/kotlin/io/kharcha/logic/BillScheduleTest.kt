package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class BillScheduleTest {
    // JS d(y, m0, day) uses 0-based months; here m is 0-based to match verbatim.
    private fun d(y: Int, m: Int, day: Int): Long =
        LocalDateTime.of(y, m + 1, day, 12, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val dayMs = 86_400_000L

    private fun bill(
        id: String = "b1", merchant: String = "Netflix", amountPaise: Long = 64900L,
        cadence: BillCadence = BillCadence.MONTHLY, nextDueMs: Long = d(2026, 0, 31),
        anchorMs: Long? = null, paymentsMade: Long = 0L, totalPayments: Long? = null,
        active: Boolean = true,
    ) = TrackedBill(
        id, merchant, amountPaise, cadence, nextDueMs, anchorMs = anchorMs,
        lastPaidMs = null, paymentsMade = paymentsMade, totalPayments = totalPayments,
        fundingAccountKey = null, active = active, note = null,
    )

    @Test fun monthlyJan31ClampsNoDrift() {
        val b = bill()
        assertEquals(d(2026, 1, 28), BillSchedule.nextDueAfter(b, d(2026, 1, 1)))
        assertEquals(d(2026, 2, 31), BillSchedule.nextDueAfter(b, d(2026, 2, 1)))
        assertEquals(d(2026, 0, 31), BillSchedule.nextDueAfter(b, d(2026, 0, 31)))
    }

    @Test fun monthlyJan30Clamps() {
        val b = bill(nextDueMs = d(2026, 0, 30))
        assertEquals(d(2026, 1, 28), BillSchedule.nextDueAfter(b, d(2026, 1, 1)))
        assertEquals(d(2026, 2, 30), BillSchedule.nextDueAfter(b, d(2026, 2, 1)))
    }

    @Test fun monthlyFeb29AnchorKeepsDayInLongerMonths() {
        // Regression: withYear before withMonth clamped Feb 29 -> Feb 28 first, so
        // Jan 2025 projected Jan 28 instead of Jan 29 (JS new Date(y, m, min(day, lastDay))).
        val b = bill(nextDueMs = d(2024, 1, 29))
        assertEquals(d(2025, 0, 29), BillSchedule.nextDueAfter(b, d(2025, 0, 1)))
        assertEquals(d(2025, 1, 28), BillSchedule.nextDueAfter(b, d(2025, 1, 1)))
    }

    @Test fun nextDueAfterBeforeAnchorReturnsAnchor() {
        val b = bill(cadence = BillCadence.WEEKLY, nextDueMs = d(2026, 0, 5))
        assertEquals(d(2026, 0, 5), BillSchedule.nextDueAfter(b, d(2025, 11, 1)))
        assertEquals(d(2026, 0, 5), BillSchedule.nextDueAfter(b, d(2026, 0, 5)))
    }

    @Test fun weeklyExact7DayIncrements() {
        val anchor = d(2026, 0, 5)
        val b = bill(cadence = BillCadence.WEEKLY, nextDueMs = anchor)
        assertEquals(anchor + 7 * dayMs, BillSchedule.nextDueAfter(b, anchor + 3 * dayMs))
        assertEquals(anchor + 7 * dayMs, BillSchedule.nextDueAfter(b, anchor + 7 * dayMs))
        assertEquals(anchor + 14 * dayMs, BillSchedule.nextDueAfter(b, anchor + 8 * dayMs))
    }

    @Test fun yearlyFeb29Clamps() {
        val b = bill(cadence = BillCadence.YEARLY, nextDueMs = d(2024, 1, 29))
        assertEquals(d(2025, 1, 28), BillSchedule.nextDueAfter(b, d(2025, 0, 1)))
        assertEquals(d(2028, 1, 29), BillSchedule.nextDueAfter(b, d(2028, 0, 1)))
    }

    @Test fun occurrencesBetweenEdgesAndReversed() {
        val b = bill()
        assertEquals(
            listOf(d(2026, 1, 28), d(2026, 2, 31)),
            BillSchedule.occurrencesBetween(b, d(2026, 1, 28), d(2026, 2, 31)),
        )
        assertEquals(emptyList<Long>(), BillSchedule.occurrencesBetween(b, d(2026, 2, 1), d(2026, 2, 30)))
        assertEquals(emptyList<Long>(), BillSchedule.occurrencesBetween(b, d(2026, 2, 30), d(2026, 2, 1)))
    }

    @Test fun occurrencesBetweenWeeklyExpansion() {
        val anchor = d(2026, 0, 5)
        val b = bill(cadence = BillCadence.WEEKLY, nextDueMs = anchor)
        assertEquals(
            listOf(anchor, anchor + 7 * dayMs, anchor + 14 * dayMs),
            BillSchedule.occurrencesBetween(b, anchor, anchor + 14 * dayMs),
        )
        assertEquals(emptyList<Long>(), BillSchedule.occurrencesBetween(b, anchor + dayMs, anchor + 6 * dayMs))
    }

    @Test fun occurrencesBetweenCapsAt64() {
        val anchor = d(2026, 0, 5)
        val b = bill(cadence = BillCadence.WEEKLY, nextDueMs = anchor)
        val out = BillSchedule.occurrencesBetween(b, anchor, anchor + 100 * 7 * dayMs)
        assertEquals(64, out.size)
        assertEquals(anchor, out[0])
        assertEquals(anchor + 63 * 7 * dayMs, out[63])
    }

    @Test fun occurrencesBetweenStopsAtFinalInstallment() {
        val b = bill(totalPayments = 5L, paymentsMade = 3L)
        val firstDue = d(2026, 0, 31)
        val finalDue = d(2026, 1, 28)
        val afterSchedule = d(2026, 3, 30)
        assertEquals(listOf(firstDue, finalDue), BillSchedule.occurrencesBetween(b, firstDue, afterSchedule))
        assertEquals(listOf(finalDue), BillSchedule.occurrencesBetween(b, finalDue, afterSchedule))
        assertEquals(emptyList<Long>(), BillSchedule.occurrencesBetween(b, finalDue + 1, afterSchedule))
    }

    @Test fun storedAnchorFiniteStopsAtFinal() {
        val b = bill(anchorMs = d(2026, 0, 31), nextDueMs = d(2026, 1, 28), totalPayments = 3L, paymentsMade = 1L)
        assertEquals(
            listOf(d(2026, 1, 28), d(2026, 2, 31)),
            BillSchedule.occurrencesBetween(b, d(2026, 1, 1), d(2026, 5, 30)),
        )
        assertEquals(emptyList<Long>(), BillSchedule.occurrencesBetween(b, d(2026, 2, 31) + 1, d(2026, 5, 30)))
        assertNull(BillSchedule.nextDueAfter(b, d(2026, 2, 31) + 1))
    }

    @Test fun farFutureWindowResolves() {
        val b = bill(cadence = BillCadence.WEEKLY, nextDueMs = d(2020, 0, 6))
        val from = d(2035, 0, 1)
        val next = BillSchedule.nextDueAfter(b, from)
        assertTrue(next != null && next >= from && next < from + 7 * dayMs)
        assertTrue(BillSchedule.occurrencesBetween(b, from, d(2035, 1, 1)).isNotEmpty())
    }

    @Test fun isBillEndedOnlyAtTotal() {
        assertTrue(BillSchedule.isBillEnded(bill(totalPayments = 3L, paymentsMade = 3L)))
        assertTrue(BillSchedule.isBillEnded(bill(totalPayments = 3L, paymentsMade = 4L)))
        assertEquals(false, BillSchedule.isBillEnded(bill(totalPayments = 3L, paymentsMade = 2L)))
        assertEquals(false, BillSchedule.isBillEnded(bill(totalPayments = null, paymentsMade = 99L)))
        assertTrue(BillSchedule.isBillEnded(bill(totalPayments = 0L, paymentsMade = 0L)))
    }

    @Test fun endedBillHasNoOccurrences() {
        val b = bill(totalPayments = 2L, paymentsMade = 2L)
        assertNull(BillSchedule.nextDueAfter(b, d(2025, 0, 1)))
        assertEquals(emptyList<Long>(), BillSchedule.occurrencesBetween(b, d(2026, 0, 1), d(2026, 11, 31)))
    }

    @Test fun storedAnchorSurvivesClampedAdvance() {
        val b = bill(nextDueMs = d(2026, 1, 28), anchorMs = d(2026, 0, 31))
        assertEquals(d(2026, 0, 31), BillSchedule.recurrenceAnchorMs(b))
        assertEquals(d(2026, 2, 31), BillSchedule.nextDueAfter(b, d(2026, 1, 28) + 1))
        assertEquals(
            listOf(d(2026, 2, 31), d(2026, 3, 30)),
            BillSchedule.occurrencesBetween(b, d(2026, 2, 1), d(2026, 3, 30)),
        )
    }

    @Test fun absentOrInvalidAnchorFallsBack() {
        // JS NaN-anchor row excluded: unrepresentable in Long API.
        assertEquals(d(2026, 0, 31), BillSchedule.recurrenceAnchorMs(bill()))
        assertEquals(d(2026, 0, 31), BillSchedule.recurrenceAnchorMs(bill(anchorMs = null)))
        assertEquals(d(2026, 0, 31), BillSchedule.recurrenceAnchorMs(bill(anchorMs = 0)))
        assertEquals(d(2026, 2, 31), BillSchedule.nextDueAfter(bill(anchorMs = -5), d(2026, 2, 1)))
    }

    @Test fun queriesExcludeBeforeNextUnpaid() {
        val b = bill(anchorMs = d(2026, 0, 31), nextDueMs = d(2026, 1, 28))
        assertEquals(d(2026, 1, 28), BillSchedule.nextDueAfter(b, d(2026, 0, 1)))
        assertEquals(
            listOf(d(2026, 1, 28), d(2026, 2, 31)),
            BillSchedule.occurrencesBetween(b, d(2026, 0, 1), d(2026, 2, 31)),
        )
    }

    @Test fun reconciledAnchorDueEditReanchors() {
        val b = bill(anchorMs = d(2026, 0, 31), nextDueMs = d(2026, 0, 31))
        assertEquals(d(2026, 1, 15), BillSchedule.reconciledAnchorMs(b, patchNextDueMs = d(2026, 1, 15)))
    }

    @Test fun reconciledAnchorCadenceEditReanchors() {
        val b = bill(anchorMs = d(2026, 0, 31), nextDueMs = d(2026, 1, 28))
        assertEquals(d(2026, 1, 28), BillSchedule.reconciledAnchorMs(b, patchCadence = BillCadence.WEEKLY))
    }

    @Test fun reconciledAnchorNoChangePreserves() {
        val b = bill(anchorMs = d(2026, 0, 31), nextDueMs = d(2026, 1, 28))
        assertEquals(d(2026, 0, 31), BillSchedule.reconciledAnchorMs(b))
        assertEquals(d(2026, 0, 31), BillSchedule.reconciledAnchorMs(b, patchNextDueMs = d(2026, 1, 28)))
    }

    @Test fun scheduleFunctionsDoNotMutateInput() {
        val b = bill()
        val before = b.nextDueMs
        assertEquals(d(2026, 2, 31), BillSchedule.nextDueAfter(b, d(2026, 2, 1)))
        assertEquals(listOf(d(2026, 1, 28)), BillSchedule.occurrencesBetween(b, d(2026, 1, 1), d(2026, 2, 28)))
        assertEquals(before, b.nextDueMs)
    }
}
