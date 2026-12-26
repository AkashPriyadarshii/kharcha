package io.kharcha.data

import io.kharcha.engine.StoredTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateTransactionClassificationTest {

    private fun tx(
        merchant: String = "SWIGGY",
        category: String = "Food",
        note: String? = null,
        isIncome: Boolean = false,
        needsReview: Boolean = false,
    ) = StoredTransaction(
        id = 7,
        amountPaise = 12_345,
        merchant = merchant,
        category = category,
        isIncome = isIncome,
        upiRef = null,
        balancePaise = null,
        accountMask = null,
        bankName = null,
        needsReview = needsReview,
        paymentMethod = null,
        note = note,
        sender = "VMKHAR",
        timestampMs = 1_700_000_000_000L,
        contentHash = "0",
        isDeleted = false,
    )

    // ---- transactionFieldChanged (useKharchaStore.ts:3346-3352, minus amount) ----

    @Test
    fun fieldChanged_identicalSaveIsNoChange() {
        val current = tx(note = "lunch", isIncome = true)
        assertFalse(transactionFieldChanged(current, "SWIGGY", "Food", "lunch", true))
        // isIncome null = leave unchanged, never itself a change.
        assertFalse(transactionFieldChanged(current, "SWIGGY", "Food", "lunch", null))
    }

    @Test
    fun fieldChanged_eachFieldAloneCounts() {
        val current = tx(note = "lunch")
        assertTrue(transactionFieldChanged(current, "ZOMATO", "Food", "lunch", null))
        assertTrue(transactionFieldChanged(current, "SWIGGY", "Travel", "lunch", null))
        assertTrue(transactionFieldChanged(current, "SWIGGY", "Food", "dinner", null))
        assertTrue(transactionFieldChanged(current, "SWIGGY", "Food", "lunch", true))
    }

    @Test
    fun fieldChanged_noteNullVersusEmptyStringCounts() {
        // JS: note !== (currentTx.note ?? null) — "" is not null.
        assertTrue(transactionFieldChanged(tx(note = null), "SWIGGY", "Food", "", null))
        assertTrue(transactionFieldChanged(tx(note = ""), "SWIGGY", "Food", null, null))
        assertFalse(transactionFieldChanged(tx(note = null), "SWIGGY", "Food", null, null))
    }

    // ---- correctionKindForUpdate (useKharchaStore.ts:3358-3360) ----

    @Test
    fun correctionKind_allFourPreSaveCombinations() {
        assertEquals(
            CorrectionEventKind.FIX_FIELDS,
            correctionKindForUpdate(tx(needsReview = true), "ZOMATO", "Food", null, null),
        )
        assertEquals(
            CorrectionEventKind.APPROVE_AS_IS,
            correctionKindForUpdate(tx(needsReview = true), "SWIGGY", "Food", null, null),
        )
        assertEquals(
            CorrectionEventKind.EDIT_NEVER_REVIEWED,
            correctionKindForUpdate(tx(needsReview = false), "ZOMATO", "Food", null, null),
        )
        assertNull(correctionKindForUpdate(tx(needsReview = false), "SWIGGY", "Food", null, null))
    }

    @Test
    fun correctionKind_missingRowIsNull() {
        // JS: currentTx undefined (unknown/deleted id) -> no event, even with edits.
        assertNull(correctionKindForUpdate(null, "ZOMATO", "Food", "x", true))
    }

    // ---- applyCorrectionEvent (storeHelpers.ts:432-439) ----

    @Test
    fun applyCorrectionEvent_incrementsOnlyItsCounter() {
        val base = CorrectionEventCounters(approveAsIs = 1, fixFields = 2, editNeverReviewed = 3)
        assertEquals(CorrectionEventCounters(2, 2, 3), applyCorrectionEvent(base, CorrectionEventKind.APPROVE_AS_IS))
        assertEquals(CorrectionEventCounters(1, 3, 3), applyCorrectionEvent(base, CorrectionEventKind.FIX_FIELDS))
        assertEquals(CorrectionEventCounters(1, 2, 4), applyCorrectionEvent(base, CorrectionEventKind.EDIT_NEVER_REVIEWED))
        // Input never mutated.
        assertEquals(CorrectionEventCounters(1, 2, 3), base)
    }

    @Test
    fun applyCorrectionEvent_nullKindReturnsSanitizedBase() {
        assertEquals(
            CorrectionEventCounters(0, 5, 0),
            applyCorrectionEvent(CorrectionEventCounters(-1, 5, -9), null),
        )
    }

    @Test
    fun applyCorrectionEvent_corruptBaseSanitizedBeforeIncrement() {
        assertEquals(
            CorrectionEventCounters(1, 0, 0),
            applyCorrectionEvent(CorrectionEventCounters(-4, -1, -2), CorrectionEventKind.APPROVE_AS_IS),
        )
    }
}
