package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class AccountMergeTest {
    private data class Tx(
        val id: Int,
        override val bankName: String? = null,
        override val accountMask: String? = null,
        val merchant: String = "Merchant $id",
    ) : MergeableTx<Tx> {
        override fun withAccount(bankName: String?, accountMask: String?): Tx =
            copy(bankName = bankName, accountMask = accountMask)
    }

    private fun merge(
        rows: List<Tx>,
        fromKey: String?,
        target: AccountMergeTarget?,
    ) = AccountMerge.mergeAccountTxs(rows, fromKey, target)

    private fun plan(
        rows: List<Tx>,
        fromKey: String?,
        target: AccountMergeTarget?,
    ) = AccountMerge.planAccountMerge(rows, fromKey, target)

    @Test fun exactRekeyMatchingRowGetsTargetVerbatimOthersUntouched() {
        val hit = Tx(1, "HDFC", "1234")
        val miss = Tx(2, "ICICI", "1234")
        val input = listOf(hit, miss)

        val result = merge(input, "hdfc|1234", AccountMergeTarget("ICICI", "9999"))

        assertEquals(1, result.changedCount)
        assertSame(input, result.snapshot)
        assertNotSame(input, result.txs)
        assertNotSame(hit, result.txs[0])
        assertEquals("ICICI", result.txs[0].bankName)
        assertEquals("9999", result.txs[0].accountMask)
        assertEquals(1, result.txs[0].id)
        assertEquals("Merchant 1", result.txs[0].merchant)
        assertSame(miss, result.txs[1])
        // Original rows are never mutated.
        assertEquals("HDFC", hit.bankName)
        assertEquals("1234", hit.accountMask)
    }

    @Test fun caseWhitespaceAndMaskSeparatorVariantsOfSourceMatchCanonicalKey() {
        val rows = listOf(
            Tx(1, " HDFC ", "1234"),
            Tx(2, "hdfc", "1-234"),
            Tx(3, "HDFC", "xx 001234"),
            Tx(4, "hDfC", "12 34"),
            Tx(5, "HDFC", "12"),
            Tx(6, "HDFC", null),
        )

        // Legacy (non-canonical) fromKey casing canonicalizes the same way.
        val result = merge(rows, "HDFC|1234", AccountMergeTarget("Axis", "5678"))

        assertEquals(4, result.changedCount)
        for (row in result.txs.subList(0, 4)) {
            assertEquals("Axis", row.bankName)
            assertEquals("5678", row.accountMask)
        }
        assertSame(rows[4], result.txs[4])
        assertSame(rows[5], result.txs[5])
    }

    @Test fun maskOnlySourceMatchesOnlyRowsWithNoBankNeverSameMaskBankedRow() {
        val noBank = Tx(1, null, "1234")
        val blankBank = Tx(2, "", "1-234")
        val banked = Tx(3, "HDFC", "1234")
        val input = listOf(noBank, blankBank, banked)

        val result = merge(input, "|1234", AccountMergeTarget("Axis", "9912"))

        assertEquals(2, result.changedCount)
        assertEquals("Axis", result.txs[0].bankName)
        assertEquals("9912", result.txs[0].accountMask)
        assertEquals("Axis", result.txs[1].bankName)
        assertSame(banked, result.txs[2])
    }

    @Test fun bankOnlySourceDoesNotSwallowMaskedSiblingsOfSameBank() {
        val rows = listOf(
            Tx(1, "HDFC", null),
            Tx(2, "hdfc ", ""),
            Tx(3, "HDFC", "1234"),
            Tx(4, "HDFC", "0012"),
        )

        val result = merge(rows, "hdfc|", AccountMergeTarget("ICICI", "9999"))

        assertEquals(2, result.changedCount)
        assertEquals("ICICI", result.txs[0].bankName)
        assertEquals("9999", result.txs[0].accountMask)
        assertEquals("ICICI", result.txs[1].bankName)
        assertSame(rows[2], result.txs[2])
        assertSame(rows[3], result.txs[3])
    }

    @Test fun selfMergeCanonicalTargetEqualsSourceIsNoOpAndNeverRewritesRows() {
        val rows = listOf(Tx(1, "HDFC", "1234"), Tx(2, "hdfc", "1-234"))

        val result = merge(rows, "hdfc|1234", AccountMergeTarget(" HDFC ", "1-234"))

        assertEquals(0, result.changedCount)
        assertSame(rows, result.snapshot)
        assertEquals(rows, result.txs)
        assertSame(rows[0], result.txs[0])
        assertSame(rows[1], result.txs[1])
        // Verbatim target spellings are NOT written onto rows in a self-merge.
        assertEquals("HDFC", result.txs[0].bankName)
        assertEquals("1234", result.txs[0].accountMask)
    }

    @Test fun invalidFromKeyOrEmptyTargetKeyIsNoOpPlanIsNull() {
        val rows = listOf(Tx(1, "HDFC", "1234"))
        val target = AccountMergeTarget("ICICI", "9999")

        // JS also iterates `undefined`; Kotlin `null` represents both null and undefined.
        for (badKey in listOf("", "hdfc", "|", "hdfc|12345", "hdfc|12a4", null)) {
            val result = merge(rows, badKey, target)
            assertEquals("fromKey=$badKey", 0, result.changedCount)
            assertSame(rows, result.snapshot)
            assertSame(rows[0], result.txs[0])
            assertNull(plan(rows, badKey, target))
        }

        for (badTarget in listOf(
            AccountMergeTarget("", ""),
            AccountMergeTarget("   ", "--"),
            AccountMergeTarget(null, null),
        )) {
            val result = merge(rows, "hdfc|1234", badTarget)
            assertEquals(0, result.changedCount)
            assertSame(rows, result.snapshot)
            assertSame(rows[0], result.txs[0])
            assertNull(plan(rows, "hdfc|1234", badTarget))
        }
    }

    @Test fun planCountsAffectedRowsWithoutBuildingCopiesAndPredictsMerge() {
        val rows = listOf(
            Tx(1, "HDFC", "1234"),
            Tx(2, "hdfc", "1-234"),
            Tx(3, "ICICI", "1234"),
        )
        val frozen = rows.map { it.copy() }
        val target = AccountMergeTarget("Axis", "5678")

        val plan = plan(rows, "hdfc|1234", target)
        assertEquals(AccountMergePlan(2, "axis|5678"), plan)
        assertEquals(frozen, rows)

        val result = merge(rows, "hdfc|1234", target)
        assertEquals(plan!!.affectedCount, result.changedCount)
    }

    @Test fun planForSelfMergeReportsZeroAffectedRowsWithCanonicalTargetKey() {
        val rows = listOf(Tx(1, "HDFC", "1234"))
        assertEquals(
            AccountMergePlan(0, "hdfc|1234"),
            plan(rows, "hdfc|1234", AccountMergeTarget("HDFC", "1234")),
        )
    }

    @Test fun targetStringsCopiedVerbatimWhileTargetKeyStaysCanonical() {
        val rows = listOf(Tx(1, "HDFC", "1234"))
        val target = AccountMergeTarget("  Axis Bank ", "99-12")

        assertEquals(AccountMergePlan(1, "axis bank|9912"), plan(rows, "hdfc|1234", target))

        val result = merge(rows, "hdfc|1234", target)
        assertEquals("  Axis Bank ", result.txs[0].bankName)
        assertEquals("99-12", result.txs[0].accountMask)
    }

    @Test fun frozenInputsStayUnmutatedSnapshotIsExactInputReference() {
        val hit = Tx(1, "HDFC", "1234")
        val miss = Tx(2, "Axis", "5678")
        val input = listOf(hit, miss)
        val before = input.map { it.copy() }

        val result = merge(input, "hdfc|1234", AccountMergeTarget("ICICI", "9999"))

        assertEquals(before, input)
        assertSame(input, result.snapshot)
        assertNotSame(input, result.txs)
        assertNotSame(hit, result.txs[0])
        assertSame(miss, result.txs[1])
        // Undo contract: restoring the snapshot reference restores pre-merge rows.
        assertSame(hit, result.snapshot[0])
    }

    @Test fun validMergeWithNoMatchingRowsChangesNothingEmptyInputStaysEmpty() {
        val rows = listOf(Tx(1, "Axis", "5678"))
        val target = AccountMergeTarget("ICICI", "9999")
        val result = merge(rows, "hdfc|1234", target)
        assertEquals(0, result.changedCount)
        assertSame(rows, result.snapshot)
        assertSame(rows[0], result.txs[0])
        assertEquals(AccountMergePlan(0, "icici|9999"), plan(rows, "hdfc|1234", target))

        val empty = emptyList<Tx>()
        val emptyResult = merge(empty, "hdfc|1234", target)
        assertEquals(emptyList<Tx>(), emptyResult.txs)
        assertEquals(0, emptyResult.changedCount)
        assertSame(empty, emptyResult.snapshot)
        assertEquals(AccountMergePlan(0, "icici|9999"), plan(empty, "hdfc|1234", target))
    }
}
