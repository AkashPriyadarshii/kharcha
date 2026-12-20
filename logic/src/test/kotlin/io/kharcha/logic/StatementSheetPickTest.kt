package io.kharcha.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Port of `statementSheetPick.test.mjs` (14 tests, 1:1).
 *
 * The `real XLSX` tests reuse the workbooks under
 * `src/test/resources/statement-xlsx/` where one already matches the JS
 * scenario (`cover-only`, `empty-sheet`, `numeric-dates`), plus two fixtures
 * generated with the same SheetJS code the JS test builds at run time
 * (`sheet-pick-multi`, `sheet-pick-usable`).
 */
class StatementSheetPickTest {

    private fun resourceBytes(name: String): ByteArray =
        javaClass.getResourceAsStream("/$name")!!.use { it.readBytes() }

    private val statementCsv = listOf(
        "Date,Description,Debit,Credit,Balance",
        "01/02/2026,Tea shop,10.00,,90.00",
        "02/02/2026,Salary,,1000.00,1090.00",
    ).joinToString("\n")

    private val secondCsv = listOf(
        "Date,Description,Amount",
        "03/02/2026,Bus fare,-45.50",
    ).joinToString("\n")

    private val coverCsv = listOf(
        "Welcome",
        "This workbook contains a statement on the next sheet",
    ).joinToString("\n")

    private val customCsv = listOf(
        "Txn Dt,Particulars,Amt,Running Bal",
        "01/02/2026,\"Tea, coffee\",-10.00,90.00",
        "02/02/2026,Salary,1000.00,1090.00",
    ).joinToString("\n")

    // JS: 'multi-sheet enumeration: order kept, mappable flags and row counts derived'
    @Test fun multiSheetEnumerationOrderKeptMappableFlagsAndRowCountsDerived() {
        val candidates = StatementSheetPick.candidatesFromCsvSheets(
            listOf(
                CsvSheet("Cover", coverCsv),
                CsvSheet("Jan", statementCsv),
                CsvSheet("Feb", secondCsv),
            ),
        )
        assertEquals(listOf("Cover", "Jan", "Feb"), candidates.map { it.name })
        assertEquals(listOf(false, true, true), candidates.map { it.mappable })
        assertEquals(listOf(1, 2, 1), candidates.map { it.dataRows })
        assertEquals(listOf("Date", "Description", "Debit", "Credit", "Balance"), candidates[1].headerRow)
        assertEquals(listOf("Jan", "Feb"), StatementSheetPick.mappableSheets(candidates).map { it.name })
        assertEquals(true, StatementSheetPick.needsSheetPicker(candidates))
    }

    // JS: 'single mappable sheet: no picker needed, deterministic default is that sheet'
    @Test fun singleMappableSheetNoPickerNeededDeterministicDefaultIsThatSheet() {
        val candidates = StatementSheetPick.candidatesFromCsvSheets(
            listOf(
                CsvSheet("Cover", coverCsv),
                CsvSheet("Statement", statementCsv),
            ),
        )
        assertEquals(false, StatementSheetPick.needsSheetPicker(candidates))
        // Deterministic: repeated calls, first mappable in workbook order.
        assertEquals("Statement", StatementSheetPick.defaultSheetCandidate(candidates)!!.name)
        assertEquals("Statement", StatementSheetPick.defaultSheetCandidate(candidates)!!.name)
    }

    // JS: 'multi-mappable default: first mappable in workbook order, every time'
    @Test fun multiMappableDefaultFirstMappableInWorkbookOrderEveryTime() {
        val candidates = StatementSheetPick.candidatesFromCsvSheets(
            listOf(
                CsvSheet("Feb", secondCsv),
                CsvSheet("Jan", statementCsv),
            ),
        )
        assertEquals("Feb", StatementSheetPick.defaultSheetCandidate(candidates)!!.name)
        // JS assert.equal on objects is reference identity; assertSame keeps it.
        assertSame(
            StatementSheetPick.defaultSheetCandidate(candidates),
            StatementSheetPick.defaultSheetCandidate(candidates),
        )
    }

    // JS: 'no mappable sheet: default falls back to first sheet with a usable header'
    @Test fun noMappableSheetDefaultFallsBackToFirstSheetWithUsableHeader() {
        val candidates = StatementSheetPick.candidatesFromCsvSheets(
            listOf(
                CsvSheet("Cover", coverCsv),
                CsvSheet("Odd", customCsv),
            ),
        )
        assertEquals(false, StatementSheetPick.needsSheetPicker(candidates))
        assertEquals("Odd", StatementSheetPick.defaultSheetCandidate(candidates)!!.name)
    }

    // JS: 'isSheetManuallyMappable: <3 headers can never validate, >=3 unrecognised stays mappable'
    @Test fun isSheetManuallyMappableUnder3HeadersCanNeverValidate3OrMoreUnrecognisedStaysMappable() {
        val (cover, two, three, custom) = StatementSheetPick.candidatesFromCsvSheets(
            listOf(
                CsvSheet("Cover", coverCsv),
                CsvSheet("Two", "Txn Dt,Particulars\n01/02/2026,Tea"),
                CsvSheet("Three", "Alpha,Beta,Gamma\n01/02/2026,Tea,-10.00"),
                CsvSheet("Odd", customCsv),
            ),
        )
        assertEquals(false, StatementSheetPick.isSheetManuallyMappable(cover))
        assertEquals(false, StatementSheetPick.isSheetManuallyMappable(two))
        assertEquals(true, StatementSheetPick.isSheetManuallyMappable(three))
        // Unrecognised headers remain manually mappable - manual mapping is the point.
        assertEquals(false, custom.mappable)
        assertEquals(true, StatementSheetPick.isSheetManuallyMappable(custom))
    }

    // JS: 'empty workbook handled: no candidates, no default, no picker'
    @Test fun emptyWorkbookHandledNoCandidatesNoDefaultNoPicker() {
        assertEquals(emptyList<SheetCandidate>(), StatementSheetPick.candidatesFromCsvSheets(emptyList()))
        assertNull(StatementSheetPick.defaultSheetCandidate(emptyList()))
        assertEquals(false, StatementSheetPick.needsSheetPicker(emptyList()))
        val blank = StatementSheetPick.candidatesFromCsvSheets(listOf(CsvSheet("Empty", "")))
        assertEquals(false, blank[0].mappable)
        assertEquals(emptyList<String>(), blank[0].headerRow)
        assertNull(StatementSheetPick.defaultSheetCandidate(blank))
    }

    // JS: 'initialColumnDraft prefills from auto-mapping, stays empty for unknown headers'
    @Test fun initialColumnDraftPrefillsFromAutoMappingStaysEmptyForUnknownHeaders() {
        assertEquals(
            ColumnMappingDraft(
                dateCol = 0, descriptionCol = 1, debitCol = 2,
                creditCol = 3, signedAmountCol = null, balanceCol = 4,
            ),
            StatementSheetPick.initialColumnDraft(
                listOf("Date", "Description", "Debit", "Credit", "Balance"),
            ),
        )
        assertEquals(
            ColumnMappingDraft.EMPTY,
            StatementSheetPick.initialColumnDraft(listOf("Txn Dt", "Particulars", "Amt")),
        )
    }

    // JS: 'assignColumnToRole keeps columns distinct: reassigning a column clears its old role'
    @Test fun assignColumnToRoleKeepsColumnsDistinctReassigningAColumnClearsItsOldRole() {
        var draft = StatementSheetPick.initialColumnDraft(listOf("Txn Dt", "Particulars", "Amt"))
        draft = StatementSheetPick.assignColumnToRole(draft, ColumnRole.DATE_COL, 0)
        draft = StatementSheetPick.assignColumnToRole(draft, ColumnRole.DESCRIPTION_COL, 0)
        assertNull(draft.dateCol)
        assertEquals(0, draft.descriptionCol)
        draft = StatementSheetPick.assignColumnToRole(draft, ColumnRole.DESCRIPTION_COL, null)
        assertNull(draft.descriptionCol)
    }

    // JS: 'valid custom mapping parses through the standard CSV pipeline'
    @Test fun validCustomMappingParsesThroughTheStandardCsvPipeline() {
        val draft = ColumnMappingDraft(
            dateCol = 0, descriptionCol = 1, debitCol = null,
            creditCol = null, signedAmountCol = 2, balanceCol = 3,
        )
        val headers = listOf("Txn Dt", "Particulars", "Amt", "Running Bal")
        val validated = StatementSheetPick.validateColumnMapping(headers, draft)
        assertEquals(true, validated is ColumnMappingValidation.Valid)
        val mapping = (validated as ColumnMappingValidation.Valid).mapping
        assertEquals(
            StatementHeaderMapping(
                dateCol = 0, descriptionCol = 1, debitCol = null,
                creditCol = null, balanceCol = 3, signedAmountCol = 2,
            ),
            mapping,
        )
        val parsed = StatementSheetPick.parseStatementCsvWithMapping(customCsv, draft)!!
        assertEquals(mapping, parsed.header)
        assertEquals(listOf("Tea, coffee", "Salary"), parsed.rows.map { it.description })
        assertEquals(listOf(-1000L, 100000L), parsed.rows.map { it.signedPaise })
        assertEquals(listOf(9000L, 109000L), parsed.rows.map { it.balancePaise })
        // Same result as if the file had carried canonical headers.
        val twin = listOf(
            "Date,Description,Amount,Balance",
            "01/02/2026,\"Tea, coffee\",-10.00,90.00",
            "02/02/2026,Salary,1000.00,1090.00",
        ).joinToString("\n")
        assertEquals(StatementTable.parseStatementCsv(twin), parsed)
    }

    // JS: 'invalid mappings rejected: missing roles, duplicate column, out of range, amount conflict'
    @Test fun invalidMappingsRejectedMissingRolesDuplicateColumnOutOfRangeAmountConflict() {
        val headers = listOf("Txn Dt", "Particulars", "Amt", "Running Bal")
        val base = ColumnMappingDraft(
            dateCol = 0, descriptionCol = 1, debitCol = null,
            creditCol = null, signedAmountCol = 2, balanceCol = null,
        )
        assertEquals(
            ColumnMappingValidation.Invalid(ColumnMappingError.MISSING_DATE),
            StatementSheetPick.validateColumnMapping(headers, base.copy(dateCol = null)),
        )
        assertEquals(
            ColumnMappingValidation.Invalid(ColumnMappingError.MISSING_DESCRIPTION),
            StatementSheetPick.validateColumnMapping(headers, base.copy(descriptionCol = null)),
        )
        assertEquals(
            ColumnMappingValidation.Invalid(ColumnMappingError.MISSING_AMOUNT),
            StatementSheetPick.validateColumnMapping(headers, base.copy(signedAmountCol = null)),
        )
        assertEquals(
            ColumnMappingValidation.Invalid(ColumnMappingError.DUPLICATE_COLUMN),
            StatementSheetPick.validateColumnMapping(headers, base.copy(descriptionCol = 0)),
        )
        assertEquals(
            ColumnMappingValidation.Invalid(ColumnMappingError.OUT_OF_RANGE),
            StatementSheetPick.validateColumnMapping(headers, base.copy(dateCol = 9)),
        )
        assertEquals(
            ColumnMappingValidation.Invalid(ColumnMappingError.CONFLICTING_AMOUNT),
            StatementSheetPick.validateColumnMapping(headers, base.copy(debitCol = 3)),
        )
        // parseWithMapping refuses invalid drafts instead of guessing.
        assertNull(StatementSheetPick.parseStatementCsvWithMapping(customCsv, base.copy(dateCol = null)))
        assertNull(StatementSheetPick.parseStatementCsvWithMapping(customCsv, base.copy(descriptionCol = 0)))
        assertNull(StatementSheetPick.parseStatementCsvWithMapping("", base))
    }

    // JS: 'real XLSX: two mappable sheets enumerated, default first mappable, each csv parses'
    @Test fun realXlsxTwoMappableSheetsEnumeratedDefaultFirstMappableEachCsvParses() {
        val listed = StatementSheetPick.listXlsxSheetCandidates(resourceBytes("statement-xlsx/sheet-pick-multi.xlsx"))
        // JS `assert.equal(listed.error, undefined)`: the type system encodes it, the cast fails otherwise.
        assertNull((listed as? XlsxSheetCandidatesResult.Failure)?.error)
        val candidates = (listed as XlsxSheetCandidatesResult.Success).candidates
        assertEquals(listOf("Cover", "Jan", "Feb"), candidates.map { it.name })
        assertEquals(true, StatementSheetPick.needsSheetPicker(candidates))
        assertEquals("Jan", StatementSheetPick.defaultSheetCandidate(candidates)!!.name)
        val feb = candidates.first { it.name == "Feb" }
        assertEquals(listOf("Bus"), StatementTable.parseStatementCsv(feb.csvText).rows.map { it.description })
    }

    // JS: 'real XLSX: unmappable-but-usable sheet listed for column mapping; cover-only is no-sheet'
    @Test fun realXlsxUnmappableButUsableSheetListedForColumnMappingCoverOnlyIsNoSheet() {
        val usable = StatementSheetPick.listXlsxSheetCandidates(resourceBytes("statement-xlsx/sheet-pick-usable.xlsx"))
        assertNull((usable as? XlsxSheetCandidatesResult.Failure)?.error)
        val candidates = (usable as XlsxSheetCandidatesResult.Success).candidates
        assertEquals(false, candidates[0].mappable)
        assertEquals("Odd", StatementSheetPick.defaultSheetCandidate(candidates)!!.name)

        val coverOnly = StatementSheetPick.listXlsxSheetCandidates(resourceBytes("statement-xlsx/cover-only.xlsx"))
        assertEquals(XlsxSheetCandidatesResult.Failure(XlsxError.NO_SHEET), coverOnly)
        assertEquals(
            XlsxSheetCandidatesResult.Failure(XlsxError.NO_SHEET),
            StatementSheetPick.listXlsxSheetCandidates(resourceBytes("statement-xlsx/empty-sheet.xlsx")),
        )
        assertEquals(
            XlsxSheetCandidatesResult.Failure(XlsxError.NO_SHEET),
            StatementSheetPick.listXlsxSheetCandidates(ByteArray(0)),
        )
    }

    // JS: 'real XLSX: numeric Excel dates formatted m/d/yy normalize to yyyy-mm-dd (Feb 1 and Feb 13)'
    @Test fun realXlsxNumericExcelDatesFormattedMDYyNormalizeToYyyyMmDd() {
        val listed = StatementSheetPick.listXlsxSheetCandidates(resourceBytes("statement-xlsx/numeric-dates.xlsx"))
        assertNull((listed as? XlsxSheetCandidatesResult.Failure)?.error)
        val csvText = (listed as XlsxSheetCandidatesResult.Success).candidates[0].csvText
        assertTrue(Regex("2026-02-01").containsMatchIn(csvText))
        assertTrue(Regex("2026-02-13").containsMatchIn(csvText))
        val parsed = StatementTable.parseStatementCsv(csvText)
        assertEquals(listOf("2026-02-01", "2026-02-13"), parsed.rows.map { it.dateRaw })
        assertEquals(listOf("Feb one", "Feb thirteen"), parsed.rows.map { it.description })
    }

    // JS: 'real XLSX: garbage bytes -> unreadable, no throw'
    @Test fun realXlsxGarbageBytesUnreadableNoThrow() {
        val garbage = byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0xff.toByte(), 0x00, 0x42, 0x13, 0x37)
        assertEquals(
            XlsxSheetCandidatesResult.Failure(XlsxError.UNREADABLE),
            StatementSheetPick.listXlsxSheetCandidates(garbage),
        )
    }
}
