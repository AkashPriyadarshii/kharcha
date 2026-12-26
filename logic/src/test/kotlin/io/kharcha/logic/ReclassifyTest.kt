package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReclassifyTest {
    @Test fun optionsExposeOwnTransferRefundLoanSaving() {
        val ids = RECLASSIFY_OPTIONS.map { it.id }
        assertEquals(
            listOf(ReclassifyKind.OWN_TRANSFER, ReclassifyKind.REFUND, ReclassifyKind.LOAN, ReclassifyKind.SAVING),
            ids,
        )
        for (opt in RECLASSIFY_OPTIONS) {
            // JS `typeof opt.label === 'string'` is a compile-time invariant of Kotlin's String type.
            assertTrue(opt.label is String)
            assertTrue(opt.label.length > 0)
        }
    }

    @Test fun ownTransferMovesToTransferAndIsNotIncome() {
        val res = applyReclassification(
            ReclassifiableTransaction(category = "Other", isIncome = false, note = null),
            ReclassifyKind.OWN_TRANSFER,
        )
        assertEquals("Transfer", res.category)
        assertFalse(res.isIncome)
        assertEquals("[Own Transfer]", res.note)
    }

    @Test fun refundMarksIncomeTrue() {
        val res = applyReclassification(
            ReclassifiableTransaction(category = "Shopping", isIncome = false, note = "Amazon order"),
            ReclassifyKind.REFUND,
        )
        assertEquals("Refund", res.category)
        assertTrue(res.isIncome)
        assertEquals("Amazon order · [Refund]", res.note)
    }

    @Test fun savingMovesToTransferAndIsNotIncome() {
        val res = applyReclassification(
            ReclassifiableTransaction(category = "Other", isIncome = false, note = "SIP"),
            ReclassifyKind.SAVING,
        )
        assertEquals("Transfer", res.category)
        assertFalse(res.isIncome)
        assertEquals("SIP · [Saving]", res.note)
    }

    @Test fun loanSetsCategoryAndPreservesTagsWithoutDuplicating() {
        val first = applyReclassification(
            ReclassifiableTransaction(category = "Other", isIncome = false, note = "Rahul"),
            ReclassifyKind.LOAN,
        )
        assertEquals("Loan", first.category)
        assertFalse(first.isIncome)
        assertEquals("Rahul · [Loan]", first.note)

        // JS structurally reuses ReclassifiedFields as the next tx input.
        val second = applyReclassification(
            ReclassifiableTransaction(category = first.category, isIncome = first.isIncome, note = first.note),
            ReclassifyKind.LOAN,
        )
        assertEquals("Rahul · [Loan]", second.note)

        val incomingLoan = applyReclassification(
            ReclassifiableTransaction(category = "Other", isIncome = true, note = "Rahul repaid"),
            ReclassifyKind.LOAN,
        )
        assertEquals("Loan", incomingLoan.category)
        assertTrue(incomingLoan.isIncome)
        assertEquals("Rahul repaid · [Loan]", incomingLoan.note)
    }
}
