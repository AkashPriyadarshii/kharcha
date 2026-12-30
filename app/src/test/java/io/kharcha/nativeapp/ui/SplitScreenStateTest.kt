package io.kharcha.nativeapp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitScreenStateTest {

    private fun line(
        debtorId: String = "p-1",
        debtor: String = "Asha",
        creditorId: String = "p-2",
        creditor: String = "Ravi",
        amountPaise: Long = 3334L,
    ) = SettlementLine(
        debtorId = debtorId,
        debtorName = debtor,
        creditorId = creditorId,
        creditorName = creditor,
        amountPaise = amountPaise,
    )

    @Test
    fun encodeUriComponentKeepsJsUnreservedCharacters() {
        val unreserved = "AZaz09-_.!~*'()"
        assertEquals(unreserved, SplitScreenState.encodeUriComponent(unreserved))
    }

    @Test
    fun encodeUriComponentEncodesReservedAndUnicodeAsUtf8() {
        assertEquals("Asha%20Rao", SplitScreenState.encodeUriComponent("Asha Rao"))
        assertEquals("asha%40okbank", SplitScreenState.encodeUriComponent("asha@okbank"))
        assertEquals("a%26b%3Dc%2Bd", SplitScreenState.encodeUriComponent("a&b=c+d"))
        // ₹ is U+20B9 -> E2 82 B9 in UTF-8, uppercase hex.
        assertEquals("%E2%82%B9", SplitScreenState.encodeUriComponent("₹"))
    }

    @Test
    fun buildsExactUpiUriWithVpa() {
        assertEquals(
            "upi://pay?pn=Asha%20Rao&pa=asha%40okbank&am=33.34&cu=INR&tn=Kharcha%20split",
            SplitScreenState.buildUpiUri(
                creditor = "Asha Rao",
                vpa = "asha@okbank",
                amountPaise = 3334L,
            ),
        )
    }

    @Test
    fun omitsBlankVpaAndTrimsProvidedOne() {
        assertEquals(
            "upi://pay?pn=Ravi&am=100.00&cu=INR&tn=Kharcha%20split",
            SplitScreenState.buildUpiUri(creditor = "Ravi", vpa = "   ", amountPaise = 10_000L),
        )
        assertEquals(
            "upi://pay?pn=Ravi&pa=ravi%40okhdfcbank&am=0.05&cu=INR&tn=Kharcha%20split",
            SplitScreenState.buildUpiUri(
                creditor = "Ravi",
                vpa = "  ravi@okhdfcbank ",
                amountPaise = 5L,
            ),
        )
    }

    @Test
    fun upiAmountAlwaysHasTwoDecimals() {
        assertEquals("0.05", SplitScreenState.upiAmount(5L))
        assertEquals("1.00", SplitScreenState.upiAmount(100L))
        assertEquals("33.34", SplitScreenState.upiAmount(3334L))
        assertEquals("100.00", SplitScreenState.upiAmount(10_000L))
        assertEquals("-33.34", SplitScreenState.upiAmount(-3334L))
    }

    @Test
    fun vpaValidationOnlyBlocksNonBlankInvalidValues() {
        assertNull(SplitScreenState.vpaError(""))
        assertNull(SplitScreenState.vpaError("   "))
        assertNull(SplitScreenState.vpaError("asha@okbank"))
        assertNull(SplitScreenState.vpaError("asha.rao-1@ok.hdfc"))
        assertEquals(
            SplitScreenState.INVALID_VPA_MESSAGE,
            SplitScreenState.vpaError("not-a-vpa"),
        )
    }

    @Test
    fun upiLaunchErrorIncludesDetailOnlyWhenPresent() {
        assertEquals(
            "Could not open UPI app. Add a valid payee UPI ID or pay manually.",
            SplitScreenState.upiLaunchError(null),
        )
        assertEquals(
            "Could not open UPI app (No Activity found). Add a valid payee UPI ID or pay manually.",
            SplitScreenState.upiLaunchError("No Activity found"),
        )
    }

    @Test
    fun splitBillIsRemainderPreservingAndSumsExactly() {
        assertEquals(listOf(3334L, 3333L, 3333L), SplitScreenState.splitBill(10_000L, 3))
        assertEquals(10_000L, SplitScreenState.splitBill(10_000L, 3).sum())
        assertEquals(listOf(25L, 25L), SplitScreenState.splitBill(50L, 2))
        assertTrue(SplitScreenState.splitBill(10_000L, 0).isEmpty())
        assertTrue(SplitScreenState.splitBill(10_000L, -1).isEmpty())
        assertTrue(SplitScreenState.splitBill(10_000L, 10_001).isEmpty())
    }

    @Test
    fun peopleInputClampsToJsRange() {
        assertEquals(1, SplitScreenState.peopleCount(""))
        assertEquals(1, SplitScreenState.peopleCount("0"))
        assertEquals(3, SplitScreenState.peopleCount("3"))
        assertEquals(20, SplitScreenState.peopleCount("25"))
        assertEquals(12, SplitScreenState.peopleCount("12abc"))
        assertEquals("12", SplitScreenState.sanitizePeopleInput("1a2b"))
    }

    @Test
    fun toggleSignAddsAndRemovesLeadingMinus() {
        assertEquals("-100", SplitScreenState.toggleSign("100"))
        assertEquals("100", SplitScreenState.toggleSign("-100"))
        assertEquals("-100", SplitScreenState.toggleSign("+100"))
        assertEquals("50", SplitScreenState.toggleSign(" -50 "))
        assertEquals("-", SplitScreenState.toggleSign(""))
    }

    @Test
    fun rupeesTextMatchesJsNumberString() {
        assertEquals("100", SplitScreenState.rupeesText(10_000L))
        assertEquals("100.5", SplitScreenState.rupeesText(10_050L))
        assertEquals("100.05", SplitScreenState.rupeesText(10_005L))
        assertEquals("0.01", SplitScreenState.rupeesText(1L))
        assertEquals("33.34", SplitScreenState.rupeesText(3334L))
        assertEquals("-2.5", SplitScreenState.rupeesText(-250L))
    }

    @Test
    fun longMinValueNeverWrapsNegativeInRupeesTextOrUpiAmount() {
        val rupees = SplitScreenState.rupeesText(Long.MIN_VALUE)
        val upi = SplitScreenState.upiAmount(Long.MIN_VALUE)
        assertEquals("-92233720368547758.07", rupees)
        assertEquals("-92233720368547758.07", upi)
        assertFalse(rupees.startsWith("--"))
        assertFalse(rupees.drop(1).contains('-'))
        assertFalse(upi.startsWith("--"))
        assertFalse(upi.drop(1).contains('-'))
    }

    @Test
    fun settlementRowKeyUsesIdsAndAmountNotNames() {
        val original = line(debtorId = "p-1", creditorId = "p-2", amountPaise = 500L)
        val renamed = original.copy(debtorName = "Renamed", creditorName = "Other")
        assertEquals(SplitScreenState.settlementRowKey(original), SplitScreenState.settlementRowKey(renamed))
        assertEquals("p-1->p-2:500", SplitScreenState.settlementRowKey(original))
    }

    @Test
    fun settlementPayloadMapsToTheJsLedgerRow() {
        val payload = SplitScreenState.settlementPayload(line(debtor = "Asha", creditor = "Ravi", amountPaise = 3334L))
        assertEquals(3334L, payload.amountPaise)
        assertEquals("Asha → Ravi", payload.merchant)
        assertEquals("Transfer", payload.category)
        assertEquals("Split settlement", payload.note)
    }
}
