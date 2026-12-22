package io.kharcha.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReimbursementStoreTest {

    private val dinner = Reimbursement(
        id = "rmb-1-0",
        person = "Asha",
        direction = ReimbursementDirection.OWED_TO_ME,
        amountPaise = 45_000L,
        createdAtMs = 1_700_000_000_000L,
        txId = "tx-42",
        note = "Dinner split",
    )

    private val cab = Reimbursement(
        id = "rmb-1-1",
        person = "Ravi",
        direction = ReimbursementDirection.I_OWE,
        amountPaise = 12_000L,
        createdAtMs = 1_700_000_100_000L,
        settledAtMs = 1_700_000_200_000L,
    )

    // ---- parse / serialize round-trip ----

    @Test
    fun missingOrBlankPayloadYieldsEmptyLedger() {
        assertEquals(emptyList<Reimbursement>(), parseReimbursements(null))
        assertEquals(emptyList<Reimbursement>(), parseReimbursements(""))
        assertEquals(emptyList<Reimbursement>(), parseReimbursements("   "))
    }

    @Test
    fun parseAndSerializeRoundTrip() {
        val records = listOf(dinner, cab)
        val serialized = serializeReimbursements(records)
        assertEquals(records, parseReimbursements(serialized))
        // Parsing an already canonical payload is idempotent.
        assertEquals(serialized, serializeReimbursements(parseReimbursements(serialized)))
    }

    @Test
    fun separatorsInFreeTextAreEscapedAndSurviveRoundTrip() {
        val tricky = dinner.copy(person = "Asha | Ravi; 50% ", note = "a|b;c%")
        val serialized = serializeReimbursements(listOf(tricky))
        assertTrue(serialized.contains("%7C"))
        assertTrue(serialized.contains("%3B"))
        assertTrue(serialized.contains("%25"))
        assertEquals(listOfNotNull(sanitizeReimbursement(tricky)), parseReimbursements(serialized))
    }

    // ---- junk sanitizer ----

    @Test
    fun junkRecordsAreDroppedWithoutFailingTheLedger() {
        val good = serializeReimbursements(listOf(dinner))
        val raw = listOf(
            good,
            "only|three|fields",
            "id-2|nope|100|Person|||0|",
            "id-3|owedToMe|abc|Person|||0|",
            "id-4|owedToMe|0|Person|||0|",
            "|owedToMe|100|Person|||0|",
            good, // duplicate id: first wins
        ).joinToString(";")
        assertEquals(listOf(dinner), parseReimbursements(raw))
    }

    @Test
    fun amountsClampToTheSaneMaxAndNonPositiveOnesDropTheRecord() {
        assertEquals(
            MAX_REIMBURSEMENT_PAISE,
            sanitizeReimbursement(dinner.copy(amountPaise = Long.MAX_VALUE))?.amountPaise,
        )
        assertNull(sanitizeReimbursement(dinner.copy(amountPaise = 0L)))
        assertNull(sanitizeReimbursement(dinner.copy(amountPaise = -5L)))
    }

    @Test
    fun settledTimeClampsToCreationAndTimestampsClampToTheJsSafeBound() {
        val settledBeforeCreation = dinner.copy(settledAtMs = 5L)
        assertEquals(
            dinner.createdAtMs,
            sanitizeReimbursement(settledBeforeCreation)?.settledAtMs,
        )
        assertEquals(
            MAX_REIMBURSEMENT_TIMESTAMP_MS,
            sanitizeReimbursement(dinner.copy(createdAtMs = Long.MAX_VALUE))?.createdAtMs,
        )
        assertEquals(
            MAX_REIMBURSEMENT_TIMESTAMP_MS,
            sanitizeReimbursement(dinner.copy(settledAtMs = Long.MAX_VALUE))?.settledAtMs,
        )
    }

    @Test
    fun badPersonDropsTheRecordButBadNoteOrTxIdOnlyDropsThatField() {
        assertNull(sanitizeReimbursement(dinner.copy(person = "   ")))
        assertNull(sanitizeReimbursement(dinner.copy(person = "bad\u0000name")))
        val clean = sanitizeReimbursement(dinner.copy(note = "bad\nnote", txId = "bad\u0001id"))
        assertEquals("", clean?.note)
        assertNull(clean?.txId)
        assertEquals(dinner.id, clean?.id)
    }

    @Test
    fun noteIsTruncatedToTheBound() {
        val longNote = "x".repeat(REIMBURSEMENT_NOTE_MAX_LENGTH + 50)
        assertEquals(
            REIMBURSEMENT_NOTE_MAX_LENGTH,
            sanitizeReimbursement(dinner.copy(note = longNote))?.note?.length,
        )
    }

    @Test
    fun ledgerIsCappedAtTheMaxEntriesInEncounterOrder() {
        val many = (0 until REIMBURSEMENTS_MAX_ENTRIES + 20).map { dinner.copy(id = "id-$it") }
        val clean = sanitizeReimbursements(many)
        assertEquals(REIMBURSEMENTS_MAX_ENTRIES, clean.size)
        assertEquals("id-0", clean.first().id)
        assertEquals("id-${REIMBURSEMENTS_MAX_ENTRIES - 1}", clean.last().id)
    }

    @Test
    fun duplicateIdsKeepTheFirstRecord() {
        val first = dinner.copy(person = "First")
        val second = dinner.copy(person = "Second")
        assertEquals(listOf(first), sanitizeReimbursements(listOf(first, second)))
    }

    // ---- id generation ----

    @Test
    fun nextIdIsDeterministicAndAvoidsExistingIds() {
        val existing = listOf(dinner.copy(id = "rmb-100-0"))
        assertEquals("rmb-100-1", nextReimbursementId(existing, 100L))
        assertEquals("rmb-100-0", nextReimbursementId(emptyList(), 100L))
        assertEquals("rmb-0-0", nextReimbursementId(emptyList(), -5L))
    }
}
