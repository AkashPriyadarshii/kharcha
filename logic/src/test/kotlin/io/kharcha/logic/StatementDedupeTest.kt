package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class StatementDedupeTest {
    private val day0: Long = LocalDateTime.of(2026, 1, 5, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val dayMs = 86_400_000L
    private fun at(dayStart: Long, hour: Int = 0, minute: Int = 0): Long {
        val d = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(dayStart), ZoneId.systemDefault())
        return LocalDateTime.of(d.year, d.monthValue, d.dayOfMonth, hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    private fun draft(dateMs: Long = day0, amountPaise: Long = 50000L, isIncome: Boolean = false, merchant: String = "Cafe", reference: String? = null) =
        StatementMatchDraft(dateMs, amountPaise, isIncome, merchant, reference)

    private fun existing(amountPaise: Long = 50000L, isIncome: Boolean = false, merchant: String = "Cafe", note: String? = null, timestampMs: Long = at(day0, 9, 30), isDeleted: Boolean? = false, upiRef: String? = null) =
        StatementMatchExisting(amountPaise, isIncome, merchant, note, upiRef, timestampMs, isDeleted)

    @Test fun statementHashKeyFormat() {
        assertEquals("$day0|50000|cafe", StatementDedupe.statementHashKey(day0, 50000L, "Cafe"))
    }

    @Test fun statementHashKeyNormalization() {
        assertEquals("$day0|100|blue cafe house", StatementDedupe.statementHashKey(day0, 100L, "  Blue   CAFE\tHouse "))
    }

    @Test fun hashTierMatches() {
        val m = StatementDedupe.matchStatementRows(listOf(draft(merchant = "  CAFE ")), listOf(existing(merchant = "cafe")))
        assertEquals(mapOf(0 to StatementDuplicateVerdict.DUPLICATE_HASH), m)
    }

    @Test fun hashTierBucketsExistingTimeOfDay() {
        val late = existing(timestampMs = at(day0, 23, 59))
        assertEquals(StatementDuplicateVerdict.DUPLICATE_HASH, StatementDedupe.matchStatementRows(listOf(draft()), listOf(late))[0])
        val nextDayEarly = existing(timestampMs = at(day0 + dayMs, 0, 1))
        assertFalse(StatementDedupe.matchStatementRows(listOf(draft()), listOf(nextDayEarly)).containsKey(0))
    }

    @Test fun hashTierBeatsAmountDateLabel() {
        val byHash = existing(merchant = "Cafe")
        val byAmountDate = existing(merchant = "Other Shop")
        assertEquals(
            StatementDuplicateVerdict.DUPLICATE_HASH,
            StatementDedupe.matchStatementRows(listOf(draft()), listOf(byAmountDate, byHash))[0],
        )
    }

    @Test fun tierOrderBeatsDraftOrder() {
        val drafts = listOf(draft(merchant = "Other Shop"), draft())
        val m = StatementDedupe.matchStatementRows(drafts, listOf(existing()))
        assertEquals(StatementDuplicateVerdict.DUPLICATE_HASH, m[1])
        assertFalse(m.containsKey(0))
    }

    @Test fun challengerFixtureReferenceClaimsBeforePlainHashDraft() {
        val jan10: Long = LocalDateTime.of(2026, 1, 10, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val txs = listOf(existing(merchant = "Café", amountPaise = 5000L, note = "UTR123", timestampMs = at(jan10, 9, 0)))
        val drafts = listOf(
            draft(dateMs = jan10, merchant = "Café", amountPaise = 5000L, reference = null),
            draft(dateMs = jan10 + 2 * dayMs, merchant = "CaféUPI", amountPaise = 5000L, reference = "UTR123"),
        )
        val m = StatementDedupe.matchStatementRows(drafts, txs)
        assertEquals(StatementDuplicateVerdict.DUPLICATE_REFERENCE, m[1])
        assertFalse(m.containsKey(0))
    }

    @Test fun referenceTierBeatsHashLabelWhenBothMatch() {
        val d = draft(reference = "UTR12345678")
        val tx = existing(note = "UTR12345678")
        assertEquals(StatementDuplicateVerdict.DUPLICATE_REFERENCE, StatementDedupe.matchStatementRows(listOf(d), listOf(tx))[0])
    }

    @Test fun referenceInNoteWithin3DaysMerchantDiffers() {
        val d = draft(merchant = "Different Name", reference = "UTR12345678", dateMs = day0 + 3 * dayMs)
        val tx = existing(note = "paid via utr12345678 ref")
        assertEquals(StatementDuplicateVerdict.DUPLICATE_REFERENCE, StatementDedupe.matchStatementRows(listOf(d), listOf(tx))[0])
    }

    @Test fun referenceInMerchantTextCaseInsensitive() {
        val d = draft(merchant = "X", reference = "ABC123456789")
        val tx = existing(merchant = "Shop ABC123456789 end", timestampMs = at(day0 - dayMs, 12))
        assertEquals(StatementDuplicateVerdict.DUPLICATE_REFERENCE, StatementDedupe.matchStatementRows(listOf(d), listOf(tx))[0])
    }

    @Test fun referenceWindow3DaysIn4Out() {
        val inTx = existing(note = "UTR12345678", timestampMs = at(day0 - 3 * dayMs, 18))
        assertEquals(StatementDuplicateVerdict.DUPLICATE_REFERENCE, StatementDedupe.matchStatementRows(listOf(draft(reference = "UTR12345678")), listOf(inTx))[0])
        val outTx = existing(note = "UTR12345678", timestampMs = at(day0 - 4 * dayMs, 18))
        assertFalse(StatementDedupe.matchStatementRows(listOf(draft(reference = "UTR12345678")), listOf(outTx)).containsKey(0))
    }

    @Test fun referenceRequiresSameAmountAndDirection() {
        val wrongAmount = existing(note = "UTR12345678", amountPaise = 60000L, timestampMs = at(day0 + dayMs, 9))
        assertFalse(StatementDedupe.matchStatementRows(listOf(draft(reference = "UTR12345678")), listOf(wrongAmount)).containsKey(0))
        val wrongDir = existing(note = "UTR12345678", isIncome = true, timestampMs = at(day0 + dayMs, 9))
        assertFalse(StatementDedupe.matchStatementRows(listOf(draft(reference = "UTR12345678")), listOf(wrongDir)).containsKey(0))
    }

    @Test fun referenceMatchesStructuredUpiRef() {
        val tx = existing(merchant = "Cafe", note = null, upiRef = "312345678901", timestampMs = at(day0, 9, 30))
        val d = draft(merchant = "Cafe Renamed", reference = "312345678901", dateMs = day0 + dayMs)
        assertEquals(StatementDuplicateVerdict.DUPLICATE_REFERENCE, StatementDedupe.matchStatementRows(listOf(d), listOf(tx))[0])
        val wrongAmount = existing(note = null, upiRef = "312345678901", amountPaise = 60000L, timestampMs = at(day0, 9))
        assertFalse(StatementDedupe.matchStatementRows(listOf(d), listOf(wrongAmount)).containsKey(0))
        val lower = existing(note = null, upiRef = "utr312345678901", merchant = "Other", timestampMs = at(day0, 9))
        val d2 = draft(merchant = "X", reference = "UTR312345678901", dateMs = day0 + 2 * dayMs)
        assertEquals(StatementDuplicateVerdict.DUPLICATE_REFERENCE, StatementDedupe.matchStatementRows(listOf(d2), listOf(lower))[0])
    }

    @Test fun referenceClaimsOnce() {
        val drafts = listOf(draft(reference = "UTR12345678"), draft(reference = "UTR12345678"))
        val txs = listOf(existing(note = "UTR12345678", timestampMs = at(day0 + dayMs, 9)))
        val m = StatementDedupe.matchStatementRows(drafts, txs)
        assertEquals(1, m.size)
        assertEquals(StatementDuplicateVerdict.DUPLICATE_REFERENCE, m[0])
    }

    @Test fun amountDateTierMatchesDifferentMerchant() {
        val m = StatementDedupe.matchStatementRows(listOf(draft(merchant = "Renamed Shop")), listOf(existing()))
        assertEquals(StatementDuplicateVerdict.DUPLICATE_AMOUNT_DATE, m[0])
    }

    @Test fun amountDateTierNextDayNoMatch() {
        val m = StatementDedupe.matchStatementRows(listOf(draft()), listOf(existing(timestampMs = at(day0 + dayMs, 9))))
        assertFalse(m.containsKey(0))
    }

    @Test fun doubleClaimPreventionIdenticalDrafts() {
        val m = StatementDedupe.matchStatementRows(listOf(draft(), draft()), listOf(existing()))
        assertEquals(1, m.size)
        assertEquals(StatementDuplicateVerdict.DUPLICATE_HASH, m[0])
        assertFalse(m.containsKey(1))
    }

    @Test fun twoIdenticalDraftsTwoExistingBothDuplicate() {
        val m = StatementDedupe.matchStatementRows(listOf(draft(), draft()), listOf(existing(), existing()))
        assertEquals(2, m.size)
        assertEquals(StatementDuplicateVerdict.DUPLICATE_HASH, m[0])
        assertEquals(StatementDuplicateVerdict.DUPLICATE_HASH, m[1])
    }

    @Test fun tier3DoubleClaim() {
        val drafts = listOf(draft(merchant = "A"), draft(merchant = "B"))
        val m = StatementDedupe.matchStatementRows(drafts, listOf(existing(merchant = "C")))
        assertEquals(1, m.size)
        assertEquals(StatementDuplicateVerdict.DUPLICATE_AMOUNT_DATE, m[0])
    }

    @Test fun deletedExistingDoesNotBlock() {
        val m = StatementDedupe.matchStatementRows(listOf(draft()), listOf(existing(isDeleted = true)))
        assertFalse(m.containsKey(0))
    }

    @Test fun directionMismatchNeverMatches() {
        val income = existing(isIncome = true, note = "UTR12345678")
        assertFalse(StatementDedupe.matchStatementRows(listOf(draft()), listOf(income)).containsKey(0))
        assertFalse(StatementDedupe.matchStatementRows(listOf(draft(reference = "UTR12345678")), listOf(income)).containsKey(0))
    }

    @Test fun amountMismatchNeverMatchesHashOrAmountDate() {
        assertFalse(StatementDedupe.matchStatementRows(listOf(draft()), listOf(existing(amountPaise = 50001L))).containsKey(0))
    }

    @Test fun emptyDraftsOrExistingEmptyMap() {
        assertEquals(0, StatementDedupe.matchStatementRows(emptyList(), listOf(existing())).size)
        assertEquals(0, StatementDedupe.matchStatementRows(listOf(draft()), emptyList()).size)
    }

    // Frozen-input JS test: Kotlin immutable inputs by convention.

    @Test fun claimMatrixOneRowPerTier() {
        val drafts = listOf(
            draft(),
            draft(merchant = "Z", reference = "REF99999999", dateMs = day0 + 2 * dayMs),
            draft(merchant = "Other"),
            draft(merchant = "Brand New", amountPaise = 12345L),
        )
        val txs = listOf(
            existing(),
            existing(merchant = "Y", note = "ref99999999", timestampMs = at(day0, 8)),
            existing(merchant = "Third"),
        )
        val m = StatementDedupe.matchStatementRows(drafts, txs)
        assertEquals(StatementDuplicateVerdict.DUPLICATE_HASH, m[0])
        assertEquals(StatementDuplicateVerdict.DUPLICATE_REFERENCE, m[1])
        assertEquals(StatementDuplicateVerdict.DUPLICATE_AMOUNT_DATE, m[2])
        assertFalse(m.containsKey(3))
        val counts = mutableMapOf<String, Int>()
        for (v in m.values) counts[v.wire] = (counts[v.wire] ?: 0) + 1
        assertEquals(mapOf("duplicate-hash" to 1, "duplicate-reference" to 1, "duplicate-amount-date" to 1), counts)
        assertTrue(m.values.all { it.wire.isNotEmpty() })
    }
}
