package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class StatementPreviewTest {
    private val jan5: Long = LocalDateTime.of(2026, 1, 5, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun dayStart(y: Int, m0: Int, d: Int): Long =
        LocalDateTime.of(y, m0 + 1, d, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun slashDatesAreDmy() {
        assertEquals(jan5, StatementPreview.parseStatementDateMs("05/01/2026"))
        assertEquals(dayStart(2026, 0, 13), StatementPreview.parseStatementDateMs("13/01/2026"))
        assertNull(StatementPreview.parseStatementDateMs("01/13/2026"))
    }

    @Test fun dashAndDotDmySeparators() {
        assertEquals(jan5, StatementPreview.parseStatementDateMs("05-01-2026"))
        assertEquals(jan5, StatementPreview.parseStatementDateMs("05.01.2026"))
        assertEquals(jan5, StatementPreview.parseStatementDateMs("5/1/2026"))
    }

    @Test fun ymdParses() {
        assertEquals(jan5, StatementPreview.parseStatementDateMs("2026-01-05"))
        assertNull(StatementPreview.parseStatementDateMs("2026-02-31"))
    }

    @Test fun textualMonthNamesCaseInsensitive() {
        assertEquals(jan5, StatementPreview.parseStatementDateMs("05 Jan 2026"))
        assertEquals(jan5, StatementPreview.parseStatementDateMs("5 jan 2026"))
        assertEquals(jan5, StatementPreview.parseStatementDateMs("05 JANUARY 2026"))
        assertEquals(jan5, StatementPreview.parseStatementDateMs("05-Jan-2026"))
        assertNull(StatementPreview.parseStatementDateMs("05 Foo 2026"))
    }

    @Test fun twoDigitYearMapsTo2000Plus() {
        assertEquals(jan5, StatementPreview.parseStatementDateMs("05/01/26"))
        assertEquals(dayStart(2000, 0, 5), StatementPreview.parseStatementDateMs("05/01/00"))
        assertEquals(dayStart(2099, 0, 5), StatementPreview.parseStatementDateMs("05/01/99"))
        assertEquals(jan5, StatementPreview.parseStatementDateMs("05 Jan 26"))
    }

    @Test fun realCalendarDatesOnly() {
        assertNull(StatementPreview.parseStatementDateMs("31/02/2026"))
        assertNull(StatementPreview.parseStatementDateMs("29/02/2026"))
        assertEquals(dayStart(2024, 1, 29), StatementPreview.parseStatementDateMs("29/02/2024"))
        assertNull(StatementPreview.parseStatementDateMs("31/04/2026"))
    }

    @Test fun resultIsLocalDayStartSurroundingSpacesTolerated() {
        val ms = StatementPreview.parseStatementDateMs(" 05/01/2026 ")
        assertEquals(jan5, ms)
        val d = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms!!), ZoneId.systemDefault())
        assertEquals(0, d.hour)
        assertEquals(0, d.minute)
        assertEquals(0, d.second)
    }

    @Test fun garbageUnsupportedShapesNull() {
        assertNull(StatementPreview.parseStatementDateMs(""))
        assertNull(StatementPreview.parseStatementDateMs("garbage"))
        assertNull(StatementPreview.parseStatementDateMs("Jan 05 2026"))
        assertNull(StatementPreview.parseStatementDateMs("00/01/2026"))
        assertNull(StatementPreview.parseStatementDateMs("32/01/2026"))
        assertNull(StatementPreview.parseStatementDateMs("2026-13-01"))
    }

    @Test fun labelledUtrCaptured() {
        assertEquals("312345678901", StatementPreview.extractStatementReference("Payment UTR: 312345678901 done"))
        assertEquals("123456789012", StatementPreview.extractStatementReference("UTR123456789012"))
    }

    @Test fun refNoAndUpiRefStylesCaptured() {
        assertEquals("ABC12345XYZ", StatementPreview.extractStatementReference("Transfer Ref No. ABC12345XYZ ok"))
        assertEquals("XYZ98765ABC", StatementPreview.extractStatementReference("UPI-REF#XYZ98765ABC"))
    }

    @Test fun standalone12PlusFallback() {
        assertEquals("123456789012", StatementPreview.extractStatementReference("Paid merchant 123456789012 thanks"))
    }

    @Test fun noUsableTokenNull() {
        assertNull(StatementPreview.extractStatementReference("Coffee at the corner cafe"))
        assertNull(StatementPreview.extractStatementReference("short token ABC123 here"))
        assertNull(StatementPreview.extractStatementReference("UTR: ABC12 too short"))
    }

    private fun row(
        rowIndex: Int = 0, dateRaw: String = "05/01/2026", description: String = "Cafe",
        debitPaise: Long? = null, creditPaise: Long? = null, signedPaise: Long? = -50000L, balancePaise: Long? = null,
    ) = StatementRow(rowIndex, dateRaw, description, debitPaise, creditPaise, signedPaise, balancePaise)

    private fun parsed(rows: List<StatementRow>) = ParseStatementResult(
        rows, emptyList(), StatementHeaderMapping(0, 1, null, null, null, 0), rows.size, false,
    )

    private fun existingTx(
        id: Any = 1L, amountPaise: Long = 50000L, isIncome: Boolean = false, category: String = "Food",
        merchant: String = "Cafe", note: String? = null,
        timestampMs: Long = LocalDateTime.of(2026, 1, 5, 9, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        isDeleted: Boolean? = false,
    ) = PreviewExistingTx(id, amountPaise, isIncome, category, null, merchant, note, null, timestampMs, isDeleted)

    private val opts = StatementPreviewOpts(
        "Test Bank", "1234",
        LocalDateTime.of(2026, 1, 10, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
    )

    @Test fun unmatchedValidRowIsNewWithFullDraft() {
        val p = StatementPreview.buildStatementPreview(parsed(listOf(row())), emptyList(), opts)
        assertEquals(1, p.entries.size)
        assertEquals(StatementVerdict.NEW, p.entries[0].verdict)
        assertNull(p.entries[0].reason)
        assertEquals(jan5, p.entries[0].dateMs)
        assertEquals(
            DraftTx("Cafe", 50000L, false, "Other", "Test Bank", "1234", jan5, null),
            p.entries[0].draft,
        )
        assertEquals(1, p.newCount)
        assertEquals(0, p.duplicateCount)
        assertEquals(0, p.rejectedCount)
    }

    @Test fun signedDerivesFromDebitCreditWhenNull() {
        val debitOnly = StatementPreview.buildStatementPreview(parsed(listOf(row(signedPaise = null, debitPaise = 50000L))), emptyList(), opts)
        assertEquals(false, debitOnly.entries[0].draft?.isIncome)
        assertEquals(50000L, debitOnly.entries[0].draft?.amountPaise)
        val creditOnly = StatementPreview.buildStatementPreview(parsed(listOf(row(signedPaise = null, creditPaise = 70000L))), emptyList(), opts)
        assertEquals(true, creditOnly.entries[0].draft?.isIncome)
        assertEquals(70000L, creditOnly.entries[0].draft?.amountPaise)
        val both = StatementPreview.buildStatementPreview(
            parsed(listOf(row(signedPaise = null, creditPaise = 70000L, debitPaise = 20000L))), emptyList(), opts,
        )
        assertEquals(true, both.entries[0].draft?.isIncome)
        assertEquals(50000L, both.entries[0].draft?.amountPaise)
    }

    @Test fun positiveSignedIsIncomeNegativeExpense() {
        val inc = StatementPreview.buildStatementPreview(parsed(listOf(row(signedPaise = 25000L))), emptyList(), opts)
        assertEquals(true, inc.entries[0].draft?.isIncome)
        assertEquals(25000L, inc.entries[0].draft?.amountPaise)
    }

    @Test fun zeroAmountRejectedZeroAmount() {
        val p = StatementPreview.buildStatementPreview(parsed(listOf(row(signedPaise = 0L))), emptyList(), opts)
        assertEquals(StatementVerdict.REJECTED, p.entries[0].verdict)
        assertEquals("zero-amount", p.entries[0].reason)
        assertNull(p.entries[0].draft)
        assertEquals(jan5, p.entries[0].dateMs)
        assertEquals(1, p.rejectedCount)
    }

    @Test fun debitCreditNettingToZeroIsZeroAmount() {
        val p = StatementPreview.buildStatementPreview(
            parsed(listOf(row(signedPaise = null, debitPaise = 5000L, creditPaise = 5000L))), emptyList(), opts,
        )
        assertEquals("zero-amount", p.entries[0].reason)
    }

    @Test fun allAmountCellsNullRejectedNoAmount() {
        val p = StatementPreview.buildStatementPreview(
            parsed(listOf(row(signedPaise = null, debitPaise = null, creditPaise = null))), emptyList(), opts,
        )
        assertEquals(StatementVerdict.REJECTED, p.entries[0].verdict)
        assertEquals("no-amount", p.entries[0].reason)
        assertNull(p.entries[0].draft)
    }

    @Test fun unparseableDateRejectedBadDateFormatBeforeAmount() {
        val p = StatementPreview.buildStatementPreview(
            parsed(listOf(row(dateRaw = "not-a-date", signedPaise = null))), emptyList(), opts,
        )
        assertEquals(StatementVerdict.REJECTED, p.entries[0].verdict)
        assertEquals("bad-date-format", p.entries[0].reason)
        assertNull(p.entries[0].dateMs)
        assertNull(p.entries[0].draft)
    }

    @Test fun merchantTrimmedCapped80ReferenceInNote() {
        val long = "  " + "A".repeat(100) + " UTR: 312345678901  "
        val p = StatementPreview.buildStatementPreview(parsed(listOf(row(description = long))), emptyList(), opts)
        assertEquals(80, p.entries[0].draft?.merchant?.length)
        assertEquals("312345678901", p.entries[0].draft?.note)
    }

    @Test fun rowIndexPreserved() {
        val p = StatementPreview.buildStatementPreview(
            parsed(listOf(row(rowIndex = 7), row(rowIndex = 9, description = "Other"))), emptyList(), opts,
        )
        assertEquals(7, p.entries[0].rowIndex)
        assertEquals(9, p.entries[1].rowIndex)
    }

    @Test fun hashDuplicateVerdict() {
        val p = StatementPreview.buildStatementPreview(parsed(listOf(row())), listOf(existingTx()), opts)
        assertEquals(StatementVerdict.DUPLICATE_HASH, p.entries[0].verdict)
        assertNull(p.entries[0].reason)
        assertEquals(1, p.duplicateCount)
    }

    @Test fun amountDateDuplicateWhenMerchantDiffers() {
        val p = StatementPreview.buildStatementPreview(parsed(listOf(row())), listOf(existingTx(merchant = "Different")), opts)
        assertEquals(StatementVerdict.DUPLICATE_AMOUNT_DATE, p.entries[0].verdict)
    }

    @Test fun referenceDuplicateWithin3Days() {
        val rows = listOf(row(dateRaw = "08/01/2026", description = "Shop UTR: 312345678901"))
        val txs = listOf(existingTx(merchant = "Shop", note = "UTR 312345678901"))
        val p = StatementPreview.buildStatementPreview(parsed(rows), txs, opts)
        assertEquals(StatementVerdict.DUPLICATE_REFERENCE, p.entries[0].verdict)
    }

    @Test fun twoIdenticalRowsCannotBothClaimOneExisting() {
        val p = StatementPreview.buildStatementPreview(
            parsed(listOf(row(), row(rowIndex = 1))), listOf(existingTx()), opts,
        )
        assertEquals(StatementVerdict.DUPLICATE_HASH, p.entries[0].verdict)
        assertEquals(StatementVerdict.NEW, p.entries[1].verdict)
        assertEquals(1, p.duplicateCount)
        assertEquals(1, p.newCount)
    }

    @Test fun deletedExistingDoesNotBlock() {
        val p = StatementPreview.buildStatementPreview(parsed(listOf(row())), listOf(existingTx(isDeleted = true)), opts)
        assertEquals(StatementVerdict.NEW, p.entries[0].verdict)
    }

    @Test fun directionMismatchIsNew() {
        val p = StatementPreview.buildStatementPreview(parsed(listOf(row())), listOf(existingTx(isIncome = true)), opts)
        assertEquals(StatementVerdict.NEW, p.entries[0].verdict)
    }

    @Test fun countsSumToRowCount() {
        val rows = listOf(
            row(rowIndex = 0),
            row(rowIndex = 1, description = "Brand New", signedPaise = -1111L),
            row(rowIndex = 2, dateRaw = "bad"),
            row(rowIndex = 3, signedPaise = 0L),
        )
        val p = StatementPreview.buildStatementPreview(parsed(rows), listOf(existingTx()), opts)
        assertEquals(rows.size, p.counts.values.sum())
        assertEquals(rows.size, p.entries.size)
        assertEquals(1, p.counts["new"])
        assertEquals(1, p.counts["duplicate-hash"])
        assertEquals(2, p.counts["rejected"])
        assertEquals(p.counts["new"], p.newCount)
        assertEquals(rows.size - p.newCount - p.rejectedCount, p.duplicateCount)
        assertEquals(p.counts["rejected"], p.rejectedCount)
    }

    @Test fun bankNameAccountMaskPropagateFromOpts() {
        val p = StatementPreview.buildStatementPreview(
            parsed(listOf(row())), emptyList(), StatementPreviewOpts(null, null, opts.nowMs),
        )
        assertNull(p.entries[0].draft?.bankName)
        assertNull(p.entries[0].draft?.accountMask)
    }

    // Frozen-input JS test: Kotlin immutable inputs by convention.
}
