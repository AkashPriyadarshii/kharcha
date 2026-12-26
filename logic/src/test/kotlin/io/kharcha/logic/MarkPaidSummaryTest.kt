package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class MarkPaidSummaryTest {
    // JS d(y, m0, day, h) uses 0-based months; here m is 0-based to match verbatim.
    private fun d(y: Int, m: Int, day: Int, h: Int = 12): Long =
        LocalDateTime.of(y, m + 1, day, h, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun startOfDay(ms: Long): Long =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault())
            .toLocalDate().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val day = 86_400_000L
    private val due = d(2026, 1, 10) // 2026-02-10 noon local

    private fun bill(
        id: String = "b1",
        merchant: String = "Netflix",
        amountPaise: Long = 64900L,
        cadence: BillCadence = BillCadence.MONTHLY,
        nextDueMs: Long = due,
        lastPaidMs: Long? = null,
        paymentsMade: Long = 0,
        totalPayments: Long? = null,
        fundingAccountKey: String? = null,
        active: Boolean = true,
        note: String? = null,
    ) = TrackedBill(
        id = id, merchant = merchant, amountPaise = amountPaise, cadence = cadence,
        nextDueMs = nextDueMs, lastPaidMs = lastPaidMs, paymentsMade = paymentsMade,
        totalPayments = totalPayments, fundingAccountKey = fundingAccountKey,
        active = active, note = note,
    )

    private fun tx(
        id: Any? = "t1",
        merchant: String = "Netflix",
        amountPaise: Long = 64900L,
        isIncome: Boolean = false,
        category: String = "Subscriptions",
        timestampMs: Long = due,
        isDeleted: Boolean? = null,
    ) = MinimalTx(id, merchant, amountPaise, isIncome, category, timestampMs, isDeleted)

    @Test fun exactClaimSurfacesAmountAndChargeTimestamp() {
        val s = MarkPaidSummaries.buildMarkPaidSummary(bill(), listOf(tx()), due)
        assertEquals(due, s.dueMs)
        assertEquals(DueLabelKind.TODAY, s.dueLabelKind)
        assertEquals(MarkPaidClaim(MarkPaidClaimKind.EXACT, 64900L, null, due), s.claim)
        assertEquals(false, s.completesBill)
    }

    @Test fun priceChangeClaimSurfacesExpectedVsActualAmounts() {
        val s = MarkPaidSummaries.buildMarkPaidSummary(bill(), listOf(tx(amountPaise = 79900L)), due)
        assertEquals(
            MarkPaidClaim(MarkPaidClaimKind.PRICE_CHANGE, 79900L, 64900L, due),
            s.claim,
        )
    }

    @Test fun noMatchingChargeYieldsClaimNullNeverFabricated() {
        val s = MarkPaidSummaries.buildMarkPaidSummary(bill(), listOf(tx(merchant = "Hulu")), due)
        assertNull(s.claim)
        val empty = MarkPaidSummaries.buildMarkPaidSummary(bill(), emptyList(), due)
        assertNull(empty.claim)
    }

    @Test fun completesBillTrueOnlyAtTheFinalPaymentOfAFiniteBill() {
        val final = MarkPaidSummaries.buildMarkPaidSummary(
            bill(totalPayments = 3L, paymentsMade = 2L), emptyList(), due,
        )
        assertEquals(true, final.completesBill)
        val openEnded = MarkPaidSummaries.buildMarkPaidSummary(
            bill(totalPayments = null, paymentsMade = 2L), emptyList(), due,
        )
        assertEquals(false, openEnded.completesBill)
        val midFinite = MarkPaidSummaries.buildMarkPaidSummary(
            bill(totalPayments = 5L, paymentsMade = 1L), emptyList(), due,
        )
        assertEquals(false, midFinite.completesBill)
    }

    @Test fun futureDueDateIsExcludedFromPaidDateOptions() {
        val now = due
        val futureDue = due + 10 * day
        val s = MarkPaidSummaries.buildMarkPaidSummary(bill(nextDueMs = futureDue), emptyList(), now)
        assertEquals(DueLabelKind.LATER, s.dueLabelKind)
        assertEquals(2, s.paidDateOptions.size)
        assertTrue(s.paidDateOptions.all { it.ms <= now })
        assertFalse(s.paidDateOptions.any { it.ms == startOfDay(futureDue) })
        assertEquals(
            listOf(PaidDateKind.TODAY, PaidDateKind.YESTERDAY),
            s.paidDateOptions.map { it.kind },
        )
    }

    @Test fun pastDueDateOffersTodayYesterdayAndDueDateUniqueAndDescending() {
        val now = d(2026, 1, 10)
        val dueMs = d(2026, 1, 7)
        val s = MarkPaidSummaries.buildMarkPaidSummary(bill(nextDueMs = dueMs), emptyList(), now)
        assertEquals(DueLabelKind.OVERDUE, s.dueLabelKind)
        assertEquals(
            listOf(startOfDay(now), startOfDay(now) - day, startOfDay(dueMs)),
            s.paidDateOptions.map { it.ms },
        )
        assertEquals(
            listOf(PaidDateKind.TODAY, PaidDateKind.YESTERDAY, PaidDateKind.DUE),
            s.paidDateOptions.map { it.kind },
        )
    }

    @Test fun dueTodayDedupesTheDueOptionIntoToday() {
        val s = MarkPaidSummaries.buildMarkPaidSummary(bill(), emptyList(), due)
        assertEquals(
            listOf(PaidDateKind.TODAY, PaidDateKind.YESTERDAY),
            s.paidDateOptions.map { it.kind },
        )
    }

    @Test fun dueWithinAWeekIsSoon() {
        val s = MarkPaidSummaries.buildMarkPaidSummary(bill(nextDueMs = due + 3 * day), emptyList(), due)
        assertEquals(DueLabelKind.SOON, s.dueLabelKind)
    }

    @Test fun endedBillYieldsClaimNullEvenWithAnExactCharge() {
        val s = MarkPaidSummaries.buildMarkPaidSummary(
            bill(totalPayments = 1L, paymentsMade = 1L), listOf(tx()), due,
        )
        assertNull(s.claim)
    }

    // JS test 'non-safe-integer amounts guard the claim to null' is not representable:
    // it passes amountPaise: 64900.5, but money is Long paise in this port (never Double).
    // Replacement for the same guard: MAX_SAFE_LONG + 1 is still a Long but not a JS safe integer.
    @Test fun nonSafeIntegerAmountGuardsClaimToNull() {
        val unsafe = JsCompat.MAX_SAFE_LONG + 1L
        val s = MarkPaidSummaries.buildMarkPaidSummary(
            bill(amountPaise = unsafe), listOf(tx(amountPaise = unsafe)), due,
        )
        assertNull(s.claim)
    }
}
