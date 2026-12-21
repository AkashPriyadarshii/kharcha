package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class BillClaimTest {
    // JS d(y, m0, day) uses 0-based months; here m is 0-based to match verbatim.
    private fun d(y: Int, m: Int, day: Int): Long =
        LocalDateTime.of(y, m + 1, day, 12, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val dayMs = 86_400_000L
    private val due = d(2026, 1, 10)

    private fun bill(
        id: String = "b1", merchant: String = "Netflix", amountPaise: Long = 64900L,
        cadence: BillCadence = BillCadence.MONTHLY, nextDueMs: Long = due,
        paymentsMade: Long = 0L, totalPayments: Long? = null,
    ) = TrackedBill(
        id, merchant, amountPaise, cadence, nextDueMs,
        lastPaidMs = null, paymentsMade = paymentsMade, totalPayments = totalPayments,
        fundingAccountKey = null, active = true, note = null,
    )

    private fun tx(
        id: String? = "t1", merchant: String = "Netflix", amountPaise: Long = 64900L,
        isIncome: Boolean = false, category: String = "Entertainment",
        timestampMs: Long = due, isDeleted: Boolean? = null,
    ) = BillClaimTxLike(id, merchant, amountPaise, isIncome, category, timestampMs, isDeleted)

    @Test fun exactMatchClaims() {
        assertEquals(
            BillClaim.Exact("t1", due, 64900),
            BillClaims.findBillClaim(bill(), listOf(tx()), due),
        )
    }

    @Test fun exactWinsOverNearerRepriced() {
        val claim = BillClaims.findBillClaim(
            bill(),
            listOf(
                tx(id = "exact", timestampMs = due + dayMs),
                tx(id = "repriced", amountPaise = 79900, timestampMs = due),
            ),
            due,
        )
        assertEquals(BillClaim.Exact("exact", due, 64900), claim)
    }

    @Test fun nearestExactWins() {
        val claim = BillClaims.findBillClaim(
            bill(),
            listOf(
                tx(id = "far", timestampMs = due - 2 * dayMs),
                tx(id = "near", timestampMs = due + dayMs),
            ),
            due,
        )
        assertEquals("near", claim?.txId)
    }

    @Test fun repricedClaimsAsPriceChange() {
        assertEquals(
            BillClaim.PriceChange("t1", due, 64900, 79900),
            BillClaims.findBillClaim(bill(), listOf(tx(amountPaise = 79900)), due),
        )
    }

    @Test fun within5PercentNeither() {
        assertNull(BillClaims.findBillClaim(bill(), listOf(tx(amountPaise = 66000)), due))
    }

    @Test fun outsideBandNoClaim() {
        assertNull(BillClaims.findBillClaim(bill(), listOf(tx(amountPaise = 130000)), due))
        assertNull(BillClaims.findBillClaim(bill(), listOf(tx(amountPaise = 30000)), due))
    }

    @Test fun bandEdgesClaim() {
        val up = BillClaims.findBillClaim(bill(amountPaise = 10000), listOf(tx(amountPaise = 20000)), due)
        assertEquals(BillClaim.PriceChange("t1", due, 10000, 20000), up)
        val down = BillClaims.findBillClaim(bill(amountPaise = 10000), listOf(tx(amountPaise = 5000)), due)
        assertEquals(BillClaim.PriceChange("t1", due, 10000, 5000), down)
    }

    @Test fun chargeExactly5DaysInPlus1msOut() {
        assertEquals("t1", BillClaims.findBillClaim(bill(), listOf(tx(timestampMs = due + 5 * dayMs)), due)?.txId)
        assertEquals("t1", BillClaims.findBillClaim(bill(), listOf(tx(timestampMs = due - 5 * dayMs)), due)?.txId)
        assertNull(BillClaims.findBillClaim(bill(), listOf(tx(timestampMs = due + 5 * dayMs + 1)), due))
        assertNull(BillClaims.findBillClaim(bill(), listOf(tx(timestampMs = due - 5 * dayMs - 1)), due))
    }

    @Test fun occurrenceExactly5DaysBeforeNowAnchors() {
        assertEquals("t1", BillClaims.findBillClaim(bill(), listOf(tx()), due + 5 * dayMs)?.txId)
        assertNull(BillClaims.findBillClaim(bill(), listOf(tx()), due + 5 * dayMs + 1))
    }

    @Test fun noOccurrenceInWindowNoClaim() {
        assertNull(BillClaims.findBillClaim(bill(), listOf(tx()), d(2026, 2, 2)))
    }

    @Test fun merchantMatchingNormalizes() {
        val claim = BillClaims.findBillClaim(
            bill(merchant = "  Netflix   India "), listOf(tx(merchant = "netflix india")), due,
        )
        assertEquals("t1", claim?.txId)
    }

    @Test fun excludedCharges() {
        assertNull(BillClaims.findBillClaim(bill(), listOf(tx(isDeleted = true)), due))
        assertNull(BillClaims.findBillClaim(bill(), listOf(tx(category = "Transfer")), due))
        assertNull(BillClaims.findBillClaim(bill(), listOf(tx(isIncome = true)), due))
        assertNull(BillClaims.findBillClaim(bill(), listOf(tx(merchant = "Hulu")), due))
        assertNull(BillClaims.findBillClaim(bill(), listOf(tx(amountPaise = 0)), due))
    }

    @Test fun endedBillNoClaim() {
        val b = bill(totalPayments = 1L, paymentsMade = 1L)
        assertNull(BillClaims.findBillClaim(b, listOf(tx()), due))
        assertEquals(0, BillClaims.claimChargesForBills(listOf(b), listOf(tx()), due).size)
    }

    @Test fun claimChargesAtMostOnceEarliestDueFirst() {
        val b1 = bill(id = "b1")
        val b2 = bill(id = "b2", nextDueMs = due + 2 * dayMs)
        val map = BillClaims.claimChargesForBills(listOf(b2, b1), listOf(tx(timestampMs = due + dayMs)), due + dayMs)
        assertEquals(1, map.size)
        assertEquals("t1", map["b1"]?.txId)
        assertTrue(!map.containsKey("b2"))
    }

    @Test fun exactPassBeforePriceChangePass() {
        val early = bill(id = "early", merchant = "Stream", amountPaise = 10000)
        val late = bill(id = "late", merchant = "Stream", amountPaise = 15000, nextDueMs = due + 2 * dayMs)
        val charge = tx(id = "shared", merchant = "Stream", amountPaise = 15000, timestampMs = due + dayMs)
        val map = BillClaims.claimChargesForBills(listOf(early, late), listOf(charge), due + dayMs)
        assertTrue(!map.containsKey("early"))
        assertEquals(
            BillChargeClaim(BillClaimKind.EXACT, "shared", due + 2 * dayMs, 15000),
            map["late"],
        )
    }

    @Test fun claimChargesReportsPriceChange() {
        val map = BillClaims.claimChargesForBills(listOf(bill()), listOf(tx(id = "t9", amountPaise = 79900)), due)
        assertEquals(
            BillChargeClaim(BillClaimKind.PRICE_CHANGE, "t9", due, 79900, expectedPaise = 64900),
            map["b1"],
        )
    }

    private val weeklyDue1 = d(2026, 10, 30)
    private val weeklyDue2 = d(2026, 11, 7)
    private fun weeklyBill() =
        bill(cadence = BillCadence.WEEKLY, nextDueMs = weeklyDue1, amountPaise = 10000)

    @Test fun weeklyNearestDueDec1ClaimsNov30() {
        val now = d(2026, 11, 4)
        val claim = BillClaims.findBillClaim(
            weeklyBill(), listOf(tx(amountPaise = 10000, timestampMs = d(2026, 11, 1))), now,
        )
        assertEquals(weeklyDue1, claim?.dueMs)
        assertEquals("t1", claim?.txId)
    }

    @Test fun weeklyNearestDueDec4ClaimsDec7() {
        val now = d(2026, 11, 4)
        val claim = BillClaims.findBillClaim(
            weeklyBill(), listOf(tx(amountPaise = 10000, timestampMs = d(2026, 11, 4))), now,
        )
        assertEquals(weeklyDue2, claim?.dueMs)
    }

    @Test fun weeklyClaimChargesPicksClosestDue() {
        val now = d(2026, 11, 4)
        val early = BillClaims.claimChargesForBills(
            listOf(weeklyBill()),
            listOf(tx(id = "c1", amountPaise = 10000, timestampMs = d(2026, 11, 1))),
            now,
        )
        assertEquals(weeklyDue1, early["b1"]?.dueMs)
        val late = BillClaims.claimChargesForBills(
            listOf(weeklyBill()),
            listOf(tx(id = "c4", amountPaise = 10000, timestampMs = d(2026, 11, 4))),
            now,
        )
        assertEquals(weeklyDue2, late["b1"]?.dueMs)
    }
}
