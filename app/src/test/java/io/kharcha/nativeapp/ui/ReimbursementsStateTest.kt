package io.kharcha.nativeapp.ui

import io.kharcha.data.MAX_REIMBURSEMENT_PAISE
import io.kharcha.data.REIMBURSEMENTS_MAX_ENTRIES
import io.kharcha.data.Reimbursement
import io.kharcha.data.ReimbursementDirection
import io.kharcha.data.ReimbursementDirection.I_OWE
import io.kharcha.data.ReimbursementDirection.OWED_TO_ME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReimbursementsStateTest {

    private fun record(
        id: String,
        person: String = "Asha",
        direction: ReimbursementDirection = OWED_TO_ME,
        amountPaise: Long = 10_000L,
        createdAtMs: Long = 1_000L,
        settledAtMs: Long? = null,
        note: String = "",
    ): Reimbursement = Reimbursement(
        id = id,
        person = person,
        direction = direction,
        amountPaise = amountPaise,
        createdAtMs = createdAtMs,
        note = note,
        settledAtMs = settledAtMs,
    )

    // ---- per-person netting ----

    @Test
    fun signedPaiseFollowsDirection() {
        assertEquals(10_000L, signedReimbursementPaise(record("a", direction = OWED_TO_ME)))
        assertEquals(-10_000L, signedReimbursementPaise(record("b", direction = I_OWE)))
    }

    @Test
    fun personBalancesNetsBothDirectionsPerPerson() {
        val balances = personBalances(
            listOf(
                record("a", person = "Asha", amountPaise = 10_000L),
                record("b", person = "Asha", direction = I_OWE, amountPaise = 4_000L),
                record("c", person = "Ravi", amountPaise = 7_000L),
                record("d", person = "Ravi", direction = I_OWE, amountPaise = 7_000L),
            ),
        )
        assertEquals(listOf("Asha", "Ravi"), balances.map { it.person })
        assertEquals(10_000L, balances[0].owedToMePaise)
        assertEquals(4_000L, balances[0].iOwePaise)
        assertEquals(6_000L, balances[0].netPaise)
        assertEquals(0L, balances[1].netPaise)
    }

    @Test
    fun personBalancesGroupsCaseInsensitivelyAndKeepsFirstCasing() {
        val balances = personBalances(
            listOf(
                record("a", person = "Asha"),
                record("b", person = "asha", direction = I_OWE, amountPaise = 3_000L),
                record("c", person = "ASHA", amountPaise = 5_000L),
            ),
        )
        assertEquals(1, balances.size)
        assertEquals("Asha", balances[0].person)
        assertEquals(12_000L, balances[0].netPaise)
    }

    @Test
    fun personBalancesSortByAbsoluteNetSoDebtSurfacesToo() {
        val balances = personBalances(
            listOf(
                record("a", person = "Asha", amountPaise = 5_000L),
                record("b", person = "Ravi", direction = I_OWE, amountPaise = 9_000L),
            ),
        )
        assertEquals(listOf("Ravi", "Asha"), balances.map { it.person })
        assertEquals(-9_000L, balances[0].netPaise)
    }

    @Test
    fun personBalancesExcludesSettledRecordsByDefault() {
        val records = listOf(
            record("a", amountPaise = 10_000L),
            record("b", direction = I_OWE, amountPaise = 5_000L, settledAtMs = 2_000L),
        )
        assertEquals(10_000L, personBalances(records).single().netPaise)
        assertEquals(5_000L, personBalances(records, includeSettled = true).single().netPaise)
    }

    // ---- totals ----

    @Test
    fun totalsCountOnlyOpenRecords() {
        val totals = reimbursementsTotals(
            listOf(
                record("a", amountPaise = 10_000L),
                record("b", direction = I_OWE, amountPaise = 4_000L),
                record("c", amountPaise = 99_000L, settledAtMs = 2_000L),
            ),
        )
        assertEquals(10_000L, totals.owedToMePaise)
        assertEquals(4_000L, totals.iOwePaise)
        assertEquals(6_000L, totals.netPaise)
        assertEquals(2, totals.openCount)
        assertEquals(1, totals.settledCount)
    }

    @Test
    fun emptyLedgerHasEmptyTotalsAndLists() {
        val totals = reimbursementsTotals(emptyList())
        assertTrue(totals.isEmpty)
        assertEquals(0L, totals.netPaise)
        assertEquals(emptyList<PersonBalance>(), personBalances(emptyList()))
        assertEquals(emptyList<Reimbursement>(), openReimbursements(emptyList()))
        assertEquals(emptyList<Reimbursement>(), settledReimbursements(emptyList()))
    }

    // ---- open / settled splits ----

    @Test
    fun openAndSettledSplitsSortNewestFirst() {
        val older = record("a", createdAtMs = 1_000L)
        val newer = record("b", createdAtMs = 3_000L)
        val middle = record("c", createdAtMs = 2_000L)
        val settledLong = record("d", settledAtMs = 10_000L)
        val settledRecent = record("e", settledAtMs = 30_000L)
        val settledMiddle = record("f", settledAtMs = 20_000L)

        assertEquals(
            listOf("b", "c", "a"),
            openReimbursements(listOf(older, newer, middle)).map { it.id },
        )
        assertEquals(
            listOf("e", "f", "d"),
            settledReimbursements(listOf(settledLong, settledRecent, settledMiddle)).map { it.id },
        )
    }

    // ---- settle / undo ----

    @Test
    fun settleStampsOnceAndUndoReopens() {
        val records = listOf(record("a", createdAtMs = 1_000L))
        val settled = settleReimbursement(records, "a", nowMs = 2_000L)
        assertEquals(2_000L, settled.single().settledAtMs)
        // A second settle never re-dates an already settled record.
        assertEquals(2_000L, settleReimbursement(settled, "a", nowMs = 9_000L).single().settledAtMs)
        assertNull(undoSettleReimbursement(settled, "a").single().settledAtMs)
    }

    @Test
    fun settleClampsToCreationAndUnknownIdsAreNoOps() {
        val records = listOf(record("a", createdAtMs = 5_000L))
        assertEquals(5_000L, settleReimbursement(records, "a", nowMs = 100L).single().settledAtMs)
        assertEquals(records, settleReimbursement(records, "missing", nowMs = 100L))
        assertEquals(records, undoSettleReimbursement(records, "a"))
    }

    // ---- add / delete ----

    @Test
    fun addPrependsASanitizedRecordWithAUniqueId() {
        val first = addReimbursement(
            records = emptyList(),
            person = "  Asha  ",
            direction = OWED_TO_ME,
            amountPaise = 5_000L,
            nowMs = 100L,
            note = "  dinner  ",
        )
        assertEquals(1, first.size)
        assertEquals("rmb-100-0", first[0].id)
        assertEquals("Asha", first[0].person)
        assertEquals("dinner", first[0].note)
        assertEquals(100L, first[0].createdAtMs)

        val second = addReimbursement(first, "Ravi", I_OWE, 2_000L, nowMs = 100L)
        assertEquals("rmb-100-1", second[0].id)
        assertEquals(2, second.size)
    }

    @Test
    fun addRejectsBlankPersonOrNonPositiveAmount() {
        val records = listOf(record("a"))
        assertSame(
            records,
            addReimbursement(records, "   ", OWED_TO_ME, 5_000L, nowMs = 100L),
        )
        assertSame(
            records,
            addReimbursement(records, "Asha", OWED_TO_ME, 0L, nowMs = 100L),
        )
        assertSame(
            records,
            addReimbursement(records, "Asha", I_OWE, -5L, nowMs = 100L),
        )
    }

    @Test
    fun addAtCapKeepsTheNewRecordAndDropsTheOldestTail() {
        val full = (0 until REIMBURSEMENTS_MAX_ENTRIES).map { record("id-$it", createdAtMs = it.toLong()) }
        val next = addReimbursement(full, "Asha", OWED_TO_ME, 5_000L, nowMs = 1_000_000L)
        assertEquals(REIMBURSEMENTS_MAX_ENTRIES, next.size)
        assertEquals("rmb-1000000-0", next.first().id)
        assertTrue(next.none { it.id == "id-${REIMBURSEMENTS_MAX_ENTRIES - 1}" })
    }

    @Test
    fun deleteRemovesOnlyTheTarget() {
        val records = listOf(record("a"), record("b"))
        assertEquals(listOf("b"), deleteReimbursement(records, "a").map { it.id })
        assertEquals(records, deleteReimbursement(records, "missing"))
    }

    // ---- amount input ----

    @Test
    fun amountInputAcceptsRupeeGrammarAndRejectsJunk() {
        assertEquals(50_000L, parseReimbursementAmount("500"))
        assertEquals(125_050L, parseReimbursementAmount("1,250.50"))
        assertEquals(1_250L, parseReimbursementAmount(" 12.5 "))
        assertNull(parseReimbursementAmount(""))
        assertNull(parseReimbursementAmount("0"))
        assertNull(parseReimbursementAmount("-5"))
        assertNull(parseReimbursementAmount("abc"))
        assertNull(parseReimbursementAmount("1.234"))
        assertNull(parseReimbursementAmount("${MAX_REIMBURSEMENT_PAISE / 100 + 1}"))
    }

    // ---- labels ----

    @Test
    fun labelsReadFromTheRightSide() {
        assertEquals("Owes you", personBalanceLabel(100L))
        assertEquals("You owe", personBalanceLabel(-100L))
        assertEquals("Settled up", personBalanceLabel(0L))
        assertEquals("Owes me", reimbursementDirectionLabel(OWED_TO_ME))
        assertEquals("I owe", reimbursementDirectionLabel(I_OWE))
    }
}
