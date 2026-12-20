package io.kharcha.nativeapp.ui

import io.kharcha.logic.ColumnMappingDraft
import io.kharcha.logic.ColumnRole
import io.kharcha.logic.DraftTx
import io.kharcha.logic.ParseStatementResult
import io.kharcha.logic.SheetCandidate
import io.kharcha.logic.StatementHeaderMapping
import io.kharcha.logic.StatementPreviewEntry
import io.kharcha.logic.StatementPreviewResult
import io.kharcha.logic.StatementRejectedRow
import io.kharcha.logic.StatementRow
import io.kharcha.logic.StatementVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportStatementStateTest {

    private val header = StatementHeaderMapping(
        dateCol = 0,
        descriptionCol = 1,
        debitCol = 2,
        creditCol = null,
        balanceCol = null,
        signedAmountCol = null,
    )

    private fun row(index: Int, description: String = "Merchant $index", signed: Long = -10_000L) =
        StatementRow(index, "01/02/2026", description, 10_000L, null, signed, null)

    private fun parsed(
        rows: List<StatementRow> = emptyList(),
        rejected: List<StatementRejectedRow> = emptyList(),
    ) = ParseStatementResult(rows, rejected, header, rows.size + rejected.size, truncated = false)

    private fun draft(merchant: String = "Shop", note: String? = "REF123456789") =
        DraftTx(merchant, 10_000L, false, "Other", "HDFC", "1234", 1_000L, note)

    private fun entry(
        index: Int,
        verdict: StatementVerdict = StatementVerdict.NEW,
        draft: DraftTx? = draft(),
        reason: String? = null,
    ) = StatementPreviewEntry(index, 1_000L, draft, verdict, reason)

    private fun preview(entries: List<StatementPreviewEntry>) = StatementPreviewResult(
        entries = entries,
        counts = emptyMap(),
        newCount = entries.count { it.verdict == StatementVerdict.NEW },
        duplicateCount = entries.count {
            it.verdict != StatementVerdict.NEW && it.verdict != StatementVerdict.REJECTED
        },
        rejectedCount = entries.count { it.verdict == StatementVerdict.REJECTED },
    )

    private fun sheet(name: String, headers: List<String>, mappable: Boolean = true) =
        SheetCandidate(name, "csv", headers, mappable, dataRows = 3)

    @Test
    fun sniffUsesMagicBytesBeforeExtensionAndExtensionBeforeDefault() {
        assertEquals(StatementFileKind.CSV, sniffStatementFileKind("statement.csv"))
        assertEquals(StatementFileKind.SPREADSHEET, sniffStatementFileKind("statement.xlsx"))
        assertEquals(StatementFileKind.SPREADSHEET, sniffStatementFileKind("statement.XLS"))
        assertEquals(StatementFileKind.PDF, sniffStatementFileKind("statement.pdf"))
        // No name at all: CSV is the honest default (the parser then says the columns are unusable).
        assertEquals(StatementFileKind.CSV, sniffStatementFileKind(null))

        // Magic bytes win over a misleading extension.
        val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00)
        assertEquals(StatementFileKind.SPREADSHEET, sniffStatementFileKind("statement.csv", zip))
        assertEquals(StatementFileKind.PDF, sniffStatementFileKind("statement.csv", "%PDF-1.4".toByteArray()))
        // Plain CSV text under a spreadsheet extension: no magic bytes, so the
        // extension decides (same as the JS route) and the XLSX reader reports it.
        assertEquals(
            StatementFileKind.SPREADSHEET,
            sniffStatementFileKind("statement.xlsx", "Date,Description,Amount\n".toByteArray()),
        )
    }

    @Test
    fun displayRowsAttachSourceRowsAndAppendParserRejectsInOrder() {
        val source = parsed(
            rows = listOf(row(0), row(1)),
            rejected = listOf(StatementRejectedRow(2, "bad-amount")),
        )
        val preview = preview(
            listOf(
                entry(1, StatementVerdict.DUPLICATE_HASH, draft = null),
                entry(0, StatementVerdict.NEW),
            ),
        )

        val rows = statementDisplayRows(source, preview)

        assertEquals(listOf(0, 1, 2), rows.map { it.entry.rowIndex })
        assertEquals("Merchant 0", rows[0].sourceRow?.description)
        assertEquals(StatementVerdict.NEW, rows[0].entry.verdict)
        assertEquals(StatementVerdict.DUPLICATE_HASH, rows[1].entry.verdict)
        assertEquals(StatementVerdict.REJECTED, rows[2].entry.verdict)
        assertEquals("bad-amount", rows[2].entry.reason)
        assertNull(rows[2].sourceRow)
    }

    @Test
    fun rejectedSummaryCountsPreviewAndParserRejectsByLabel() {
        val source = parsed(
            rows = listOf(row(0), row(1)),
            rejected = listOf(StatementRejectedRow(2, "bad-amount")),
        )
        val preview = preview(
            listOf(
                entry(0, StatementVerdict.REJECTED, draft = null, reason = "bad-date-format"),
                entry(1, StatementVerdict.REJECTED, draft = null, reason = "bad-date-format"),
            ),
        )

        assertEquals(3, statementRejectedTotal(source, preview))
        assertEquals("Bad date ×2 · Bad amount ×1", statementRejectedSummary(source, preview))
        assertEquals("", statementRejectedSummary(parsed(), preview(emptyList())))
    }

    @Test
    fun tickedNewCountExcludesUntickedAndLockedRows() {
        val preview = preview(
            listOf(
                entry(0, StatementVerdict.NEW),
                entry(1, StatementVerdict.NEW),
                entry(2, StatementVerdict.DUPLICATE_AMOUNT_DATE, draft = null),
                entry(3, StatementVerdict.REJECTED, draft = null, reason = "zero-amount"),
            ),
        )

        assertEquals(2, tickedNewCount(preview, emptySet()))
        assertEquals(1, tickedNewCount(preview, setOf(1)))
        assertEquals(0, tickedNewCount(preview, setOf(0, 1)))
        assertEquals(0, tickedNewCount(null, emptySet()))
    }

    @Test
    fun sheetPickerAppearsOnlyForMultipleSelectableSheets() {
        val mappable = sheet("Statement", listOf("Date", "Description", "Amount"))
        val manual = sheet("Other", listOf("A", "B", "C"), mappable = false)
        val tooNarrow = sheet("Cover", listOf("A", "B"), mappable = false)

        assertFalse(shouldShowSheetPicker(null))
        assertFalse(shouldShowSheetPicker(listOf(mappable)))
        assertTrue(shouldShowSheetPicker(listOf(mappable, manual)))
        assertTrue(shouldShowSheetPicker(listOf(mappable, mappable.copy(name = "Second"))))
        assertFalse(shouldShowSheetPicker(listOf(mappable, tooNarrow)))
        assertEquals(2, selectableSheetCount(listOf(mappable, manual, tooNarrow)))
    }

    @Test
    fun assigningAColumnMovesItAwayFromItsPreviousRole() {
        val draft = ColumnMappingDraft(
            dateCol = 0,
            descriptionCol = 1,
            debitCol = null,
            creditCol = null,
            signedAmountCol = null,
            balanceCol = null,
        )

        val next = assignColumn(draft, ColumnRole.DESCRIPTION_COL, 0)

        assertNull(next.dateCol)
        assertEquals(0, next.descriptionCol)
        // Tapping the same column again clears it (the screen passes null).
        val cleared = assignColumn(next, ColumnRole.DESCRIPTION_COL, null)
        assertNull(cleared.descriptionCol)
    }

    @Test
    fun draftToStoredTransactionMirrorsTheJsImportMapping() {
        val stored = draftToStoredTransaction(draft(note = "  REF123456789  "))

        assertEquals(0L, stored.id)
        assertEquals(10_000L, stored.amountPaise)
        assertEquals("Shop", stored.merchant)
        assertEquals("Other", stored.category)
        assertFalse(stored.isIncome)
        assertEquals("REF123456789", stored.note)
        assertEquals("REF123456789", stored.upiRef)
        assertEquals("STATEMENT_IMPORT", stored.sender)
        assertEquals("CASH", stored.paymentMethod)
        assertEquals("HDFC", stored.bankName)
        assertEquals("1234", stored.accountMask)
        assertEquals("0", stored.contentHash)
        assertFalse(stored.needsReview)
        assertFalse(stored.isDeleted)
    }

    @Test
    fun amountTextPrefersDraftSignThenFallsBackToSourceRow() {
        val incomeDraft = draft().copy(amountPaise = 25_000L, isIncome = true)
        val draftRow = StatementDisplayRow(entry(0, draft = incomeDraft), sourceRow = null)
        assertEquals("+₹250", statementAmountText(draftRow))

        val sourceRow = StatementDisplayRow(
            entry(0, StatementVerdict.REJECTED, draft = null, reason = "bad-date-format"),
            sourceRow = row(0, signed = -12_345L),
        )
        assertEquals("-₹123.45", statementAmountText(sourceRow))

        val noAmount = StatementDisplayRow(
            entry(0, StatementVerdict.REJECTED, draft = null, reason = "no-amount"),
            sourceRow = row(0, signed = 0L),
        )
        assertEquals("—", statementAmountText(noAmount))
    }
}
