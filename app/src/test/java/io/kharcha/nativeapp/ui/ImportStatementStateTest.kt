package io.kharcha.nativeapp.ui

import io.kharcha.logic.ColumnMappingDraft
import io.kharcha.logic.ColumnRole
import io.kharcha.logic.DraftTx
import io.kharcha.logic.ParseStatementResult
import io.kharcha.logic.PreviewExistingTx
import io.kharcha.logic.SheetCandidate
import io.kharcha.logic.StatementHeaderMapping
import io.kharcha.logic.StatementPreview
import io.kharcha.logic.StatementPreviewEntry
import io.kharcha.logic.StatementPreviewOpts
import io.kharcha.logic.StatementPreviewResult
import io.kharcha.logic.StatementRejectedRow
import io.kharcha.logic.StatementRow
import io.kharcha.logic.StatementTable
import io.kharcha.logic.StatementVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream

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

    @Test
    fun rowLabelMarksNewRowsIncludedOrExcludedAndLeavesLockedRowsPlain() {
        val newRow = StatementDisplayRow(entry(0).copy(dateMs = null, draft = draft()), sourceRow = null)
        assertTrue(statementRowLabel(newRow, ticked = true).endsWith("New, included"))
        assertTrue(statementRowLabel(newRow, ticked = false).endsWith("New, excluded"))

        val duplicate = StatementDisplayRow(
            entry(1, StatementVerdict.DUPLICATE_HASH, draft = null),
            sourceRow = null,
        )
        val duplicateLabel = statementRowLabel(duplicate, ticked = true)
        assertTrue(duplicateLabel.endsWith("Duplicate"))
        assertFalse(duplicateLabel.contains("included"))
    }

    @Test
    fun amountTextHidesRealMoneyInStealthButKeepsThePlaceholder() {
        val draftRow = StatementDisplayRow(entry(0, draft = draft()), sourceRow = null)
        assertEquals(STATEMENT_STEALTH_MASK, statementAmountText(draftRow, stealth = true))

        val sourceRow = StatementDisplayRow(
            entry(0, StatementVerdict.REJECTED, draft = null, reason = "bad-date-format"),
            sourceRow = row(0, signed = -12_345L),
        )
        assertEquals(STATEMENT_STEALTH_MASK, statementAmountText(sourceRow, stealth = true))

        val noAmount = StatementDisplayRow(
            entry(0, StatementVerdict.REJECTED, draft = null, reason = "no-amount"),
            sourceRow = row(0, signed = 0L),
        )
        assertEquals("—", statementAmountText(noAmount, stealth = true))
    }

    @Test
    fun fixNoticeReportsRemainingRejectsOrADedupedFix() {
        val source = parsed(
            rows = listOf(row(0), row(1)),
            rejected = listOf(StatementRejectedRow(2, "bad-amount")),
        )
        val withRejects = preview(
            listOf(
                entry(0),
                entry(1),
                entry(2, StatementVerdict.REJECTED, draft = null, reason = "bad-date-format"),
            ),
        )
        assertEquals("Row fixed. 2 rejected rows remain.", statementFixNotice(source, withRejects, fixedRowIndex = 0))

        val single = preview(
            listOf(entry(0), entry(1, StatementVerdict.REJECTED, draft = null, reason = "zero-amount")),
        )
        assertEquals("Row fixed. 1 rejected row remains.", statementFixNotice(parsed(), single, fixedRowIndex = 0))

        val deduped = preview(listOf(entry(0, StatementVerdict.DUPLICATE_AMOUNT_DATE, draft = null)))
        assertEquals(
            "Row fixed, but it matches an existing transaction, so it stays excluded.",
            statementFixNotice(parsed(), deduped, fixedRowIndex = 0),
        )

        val clean = preview(listOf(entry(0)))
        assertEquals(
            "All rejected rows now parse. Review the list and import.",
            statementFixNotice(parsed(), clean, fixedRowIndex = 0),
        )
    }

    @Test
    fun validateRowFixParsesDateMerchantAndSignedAmount() {
        val result = validateRowFix(StatementRowFix(0, "12/03/2026", " Cafe ", "-450.50", category = " Food "))

        assertTrue(result is RowFixValidation.Valid)
        result as RowFixValidation.Valid
        assertEquals("Cafe", result.row.description)
        assertEquals("12/03/2026", result.row.dateRaw)
        assertEquals(-45_050L, result.row.signedPaise)
        assertEquals("Food", result.category)
        assertEquals(StatementPreview.parseStatementDateMs("12/03/2026"), result.dateMs)
    }

    @Test
    fun validateRowFixKeepsInvalidRowsRejectedWithFieldMessages() {
        fun invalid(fix: StatementRowFix): RowFixValidation.Invalid {
            val result = validateRowFix(fix)
            assertTrue(result is RowFixValidation.Invalid)
            return result as RowFixValidation.Invalid
        }

        val base = StatementRowFix(0, "12/03/2026", "Shop", "10")
        assertEquals(RowFixField.DATE, invalid(base.copy(dateText = " ")).field)
        assertEquals(RowFixField.MERCHANT, invalid(base.copy(merchant = " ")).field)
        assertEquals(RowFixField.AMOUNT, invalid(base.copy(amountText = "abc")).field)
        assertEquals(RowFixField.AMOUNT, invalid(base.copy(amountText = "0")).field)
        assertEquals(RowFixField.DATE, invalid(base.copy(dateText = "31/02/2026")).field)
        // A valid fix never invents a value: blank category falls back to the import default.
        assertEquals("Other", (validateRowFix(base.copy(category = "")) as RowFixValidation.Valid).category)
    }

    @Test
    fun applyRowFixesReplacesOnlyValidFixesAndKeepsRowOrder() {
        val source = parsed(
            rows = listOf(row(0), row(2)),
            rejected = listOf(StatementRejectedRow(1, "bad-amount")),
        )

        val fixed = applyRowFixes(
            source,
            mapOf(
                1 to StatementRowFix(1, "12/03/2026", "Fixed Shop", "99.50"),
                2 to StatementRowFix(2, "not a date", "Still Bad", "10"),
            ),
        )

        assertEquals(listOf(0, 1, 2), fixed.rows.map { it.rowIndex })
        assertEquals("Fixed Shop", fixed.rows[1].description)
        assertEquals(9_950L, fixed.rows[1].signedPaise)
        // An invalid draft changes nothing: row 2 keeps its original values.
        assertEquals("Merchant 2", fixed.rows[2].description)
        assertTrue(fixed.rejected.isEmpty())
    }

    @Test
    fun applyFixCategoriesCarriesEditedCategoryOnlyForValidFixes() {
        val source = preview(
            listOf(
                entry(0),
                entry(1, StatementVerdict.REJECTED, draft = null, reason = "bad-date-format"),
            ),
        )

        val next = applyFixCategories(
            source,
            mapOf(
                0 to StatementRowFix(0, "12/03/2026", "Shop", "10", category = "Food"),
                1 to StatementRowFix(1, "", "Shop", "10", category = "Travel"),
            ),
        )

        assertEquals("Food", next.entries[0].draft?.category)
        assertNull(next.entries[1].draft)
    }

    @Test
    fun fixCountsSplitReadyNeedsFixingAndDuplicates() {
        val source = parsed(
            rows = listOf(row(0), row(1), row(2)),
            rejected = listOf(StatementRejectedRow(3, "bad-amount")),
        )
        val sourcePreview = preview(
            listOf(
                entry(0),
                entry(1, StatementVerdict.DUPLICATE_HASH, draft = null),
                entry(2, StatementVerdict.REJECTED, draft = null, reason = "bad-date-format"),
            ),
        )

        val counts = statementFixCounts(source, sourcePreview)

        assertEquals(1, counts.ready)
        assertEquals(2, counts.needsFixing) // one preview reject + one parser reject
        assertEquals(1, counts.duplicates)
        assertEquals(StatementFixCounts(0, 0, 0), statementFixCounts(null, null))
    }

    @Test
    fun rowFixDraftPrefillsFromSourceRowAndFromRawCsv() {
        val fromSource = statementRowFixDraft(
            StatementDisplayRow(
                entry(3, StatementVerdict.REJECTED, draft = null, reason = "bad-date-format"),
                row(3, description = "Cafe", signed = -45_050L),
            ),
        )
        assertEquals("01/02/2026", fromSource.dateText)
        assertEquals("Cafe", fromSource.merchant)
        assertEquals("-450.50", fromSource.amountText)

        // Parser-rejected rows have no StatementRow: recover the raw cells.
        val csv = "Date,Description,Debit\n12/03/2026,Good,10\n,Missing date,20\n"
        val source = StatementTable.parseStatementCsv(csv)
        val rejected = StatementDisplayRow(
            StatementPreviewEntry(1, null, null, StatementVerdict.REJECTED, "bad-date"),
            sourceRow = null,
        )
        val fromRaw = statementRowFixDraft(rejected, source, csv)
        assertEquals("", fromRaw.dateText)
        assertEquals("Missing date", fromRaw.merchant)
        assertEquals("20", fromRaw.amountText)

        assertEquals(
            StatementRowFix(9),
            statementRowFixDraft(StatementDisplayRow(entry(9, StatementVerdict.REJECTED, draft = null), sourceRow = null)),
        )
    }

    @Test
    fun fixedRowJoinsPreviewAndDedupeStillApplies() {
        val csv = "Date,Description,Amount\n12/03/2026,Cafe,-450.50\n,Broken,-10\n"
        val raw = StatementTable.parseStatementCsv(csv)
        assertEquals(listOf(StatementRejectedRow(1, "bad-date")), raw.rejected)
        val before = StatementPreview.buildStatementPreview(raw, emptyList(), StatementPreviewOpts(null, null, 0))
        assertEquals(1, before.newCount)
        assertEquals(1, statementFixCounts(raw, before).needsFixing)

        val fixes = mapOf(1 to StatementRowFix(1, "13/03/2026", "Repair Shop", "250", category = "Repairs"))
        val fixed = applyRowFixes(raw, fixes)
        val after = applyFixCategories(
            StatementPreview.buildStatementPreview(
                fixed,
                existingTxs = listOf(
                    PreviewExistingTx(
                        id = 1L,
                        amountPaise = 25_000L,
                        isIncome = true,
                        category = "Other",
                        merchant = "Repair Shop",
                        timestampMs = StatementPreview.parseStatementDateMs("13/03/2026")!!,
                    ),
                ),
                opts = StatementPreviewOpts(null, null, 0),
            ),
            fixes,
        )

        assertEquals(2, after.entries.size)
        assertEquals(1, after.newCount)
        assertEquals(1, after.duplicateCount)
        assertEquals(0, after.rejectedCount)
        assertEquals(0, statementFixCounts(fixed, after).needsFixing)
        assertEquals("Repairs", after.entries.first { it.rowIndex == 1 }.draft?.category)
    }

    @Test
    fun newlyValidRowsAfterFixQueuesOnlyTheFixedRow() {
        val csv = "Date,Description,Amount\n12/03/2026,Valid,-50\n,Bad Shop,-99\n"
        val before = StatementTable.parseStatementCsv(csv)

        val after = applyRowFixes(before, mapOf(1 to StatementRowFix(1, "13/03/2026", "Bad Shop", "100")))

        val newly = newlyValidRowsAfterFix(before, after)
        assertEquals(1, newly.size)
        assertEquals("Bad Shop", newly[0].description)
        assertEquals(10_000L, newly[0].signedPaise)
    }

    @Test
    fun newlyValidRowsAfterFixIgnoresStillInvalidFixes() {
        val csv = "Date,Description,Amount\n12/03/2026,Valid,-50\n,Bad Shop,-99\n"
        val before = StatementTable.parseStatementCsv(csv)
        val after = applyRowFixes(before, mapOf(1 to StatementRowFix(1, "not a date", "Bad Shop", "100")))
        assertEquals(emptyList<StatementRow>(), newlyValidRowsAfterFix(before, after))
    }

    @Test
    fun newlyValidRowsAfterFixCountsADuplicateFixOnce() {
        val csv = "Date,Description,Amount\n12/03/2026,Valid,-50\n,Broken,-99\n"
        val before = StatementTable.parseStatementCsv(csv)
        val after = applyRowFixes(before, mapOf(1 to StatementRowFix(1, "12/03/2026", "Valid", "-50")))
        val newly = newlyValidRowsAfterFix(before, after)
        assertEquals(1, newly.size)
        assertEquals("Valid", newly[0].description)
        assertEquals(-5_000L, newly[0].signedPaise)
    }

    @Test
    fun newlyValidRowsAfterFixIsEmptyForIdenticalParses() {
        val csv = "Date,Description,Amount\n12/03/2026,Valid,-50\n"
        val before = StatementTable.parseStatementCsv(csv)
        assertEquals(emptyList<StatementRow>(), newlyValidRowsAfterFix(before, StatementTable.parseStatementCsv(csv)))
    }

    @Test
    fun fixNoticePointsAtTheFixedRowQueue() {
        assertEquals(
            "Row fixed. 1 fixed row ready — tap Import fixed rows.",
            statementFixNotice(parsed(), preview(listOf(entry(0))), fixedRowIndex = 0, newlyFixed = 1),
        )
        assertEquals(
            "Row fixed. 2 fixed rows ready — tap Import fixed rows.",
            statementFixNotice(parsed(), preview(listOf(entry(0))), fixedRowIndex = 0, newlyFixed = 2),
        )
    }

    @Test
    fun readStatementBytesAcceptsTheCapAndRefusesOneByteMore() {
        assertEquals(1024, readStatementBytes(ByteArrayInputStream(ByteArray(1024)), maxBytes = 1024).size)

        try {
            readStatementBytes(ByteArrayInputStream(ByteArray(1025)), maxBytes = 1024)
            fail("expected StatementTooLargeException")
        } catch (e: StatementTooLargeException) {
            assertEquals(STATEMENT_TOO_LARGE_MESSAGE, e.message)
        }
    }
}
