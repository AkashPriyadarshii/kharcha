package io.kharcha.logic

/**
 * Port of `statementSheetPick.ts`: pure sheet/column picking for spreadsheet
 * statement imports - sheet enumeration metadata, deterministic default
 * selection, and manual column mapping validation/application. No store or
 * UI code lives here.
 *
 * - [candidatesFromCsvSheets] turns per-sheet CSV text into [SheetCandidate]
 *   metadata: workbook order preserved, [SheetCandidate.mappable] means the
 *   standard header mapping in [StatementTable] recognizes the sheet, and
 *   [SheetCandidate.headerRow] is kept so the UI can offer column mapping for
 *   sheets the standard mapping rejects.
 * - Default selection is deterministic: first mappable sheet in workbook
 *   order, else the first sheet with a usable header (>= 3 non-empty cells),
 *   else null.
 * - Manual column mapping reuses the existing pipeline: a validated draft is
 *   rewritten to canonical header names and re-parsed with
 *   [StatementTable.parseStatementCsv], so amount/date row semantics never
 *   drift.
 * - [listXlsxSheetCandidates] reads every worksheet through
 *   [StatementXlsx.workbookSheetCsvTexts] (no CSV logic is duplicated here),
 *   then applies the same candidate/default rules as the CSV path.
 */
data class CsvSheet(val name: String, val csvText: String)

data class SheetCandidate(
    val name: String,
    val csvText: String,
    val headerRow: List<String>,
    val mappable: Boolean,
    val dataRows: Int,
)

/** JS union `{ candidates } | { error: 'no-sheet' | 'unreadable' }`. */
sealed interface XlsxSheetCandidatesResult {
    data class Success(val candidates: List<SheetCandidate>) : XlsxSheetCandidatesResult
    data class Failure(val error: XlsxError) : XlsxSheetCandidatesResult
}

/** JS `ColumnRole` union, in `COLUMN_ROLES` order. */
enum class ColumnRole {
    DATE_COL,
    DESCRIPTION_COL,
    DEBIT_COL,
    CREDIT_COL,
    SIGNED_AMOUNT_COL,
    BALANCE_COL,
    ;

    companion object {
        /** JS `COLUMN_ROLES` (order matters: it drives validation and rebuild). */
        val ALL: List<ColumnRole> = entries.toList()
    }
}

data class ColumnMappingDraft(
    val dateCol: Int?,
    val descriptionCol: Int?,
    val debitCol: Int?,
    val creditCol: Int?,
    val signedAmountCol: Int?,
    val balanceCol: Int?,
) {
    companion object {
        val EMPTY = ColumnMappingDraft(null, null, null, null, null, null)
    }

    operator fun get(role: ColumnRole): Int? = when (role) {
        ColumnRole.DATE_COL -> dateCol
        ColumnRole.DESCRIPTION_COL -> descriptionCol
        ColumnRole.DEBIT_COL -> debitCol
        ColumnRole.CREDIT_COL -> creditCol
        ColumnRole.SIGNED_AMOUNT_COL -> signedAmountCol
        ColumnRole.BALANCE_COL -> balanceCol
    }

    fun withRole(role: ColumnRole, col: Int?): ColumnMappingDraft = when (role) {
        ColumnRole.DATE_COL -> copy(dateCol = col)
        ColumnRole.DESCRIPTION_COL -> copy(descriptionCol = col)
        ColumnRole.DEBIT_COL -> copy(debitCol = col)
        ColumnRole.CREDIT_COL -> copy(creditCol = col)
        ColumnRole.SIGNED_AMOUNT_COL -> copy(signedAmountCol = col)
        ColumnRole.BALANCE_COL -> copy(balanceCol = col)
    }
}

/** JS validation error union `'missing-date' | ...`, mapped to an enum. */
enum class ColumnMappingError(val code: String) {
    MISSING_DATE("missing-date"),
    MISSING_DESCRIPTION("missing-description"),
    MISSING_AMOUNT("missing-amount"),
    OUT_OF_RANGE("out-of-range"),
    DUPLICATE_COLUMN("duplicate-column"),
    CONFLICTING_AMOUNT("conflicting-amount"),
}

sealed interface ColumnMappingValidation {
    data class Valid(val mapping: StatementHeaderMapping) : ColumnMappingValidation
    data class Invalid(val error: ColumnMappingError) : ColumnMappingValidation
}

private fun StatementHeaderMapping.colFor(role: ColumnRole): Int? = when (role) {
    ColumnRole.DATE_COL -> dateCol
    ColumnRole.DESCRIPTION_COL -> descriptionCol
    ColumnRole.DEBIT_COL -> debitCol
    ColumnRole.CREDIT_COL -> creditCol
    ColumnRole.SIGNED_AMOUNT_COL -> signedAmountCol
    ColumnRole.BALANCE_COL -> balanceCol
}

object StatementSheetPick {

    fun candidatesFromCsvSheets(sheets: List<CsvSheet>): List<SheetCandidate> =
        sheets.map { sheet ->
            val table = StatementTable.parseCsvText(sheet.csvText)
            val headerRow = if (table.isNotEmpty()) table[0] else emptyList()
            val mappable = StatementTable.mapStatementHeaders(headerRow) != null
            val dataRows = if (mappable) {
                StatementTable.parseStatementCsv(sheet.csvText).totalDataRows
            } else {
                var count = 0
                for (r in 1 until table.size) {
                    // JS `.trim()`: Unicode whitespace set, not Char.isWhitespace.
                    if (!table[r].all { JsCompat.trimJs(it).isEmpty() }) count += 1
                }
                count
            }
            SheetCandidate(sheet.name, sheet.csvText, headerRow, mappable, dataRows)
        }

    fun listXlsxSheetCandidates(buf: ByteArray): XlsxSheetCandidatesResult {
        return try {
            val sheets = StatementXlsx.workbookSheetCsvTexts(buf)
                .map { (name, csvText) -> CsvSheet(name, csvText) }
            val candidates = candidatesFromCsvSheets(sheets)
            if (candidates.isEmpty()) return XlsxSheetCandidatesResult.Failure(XlsxError.NO_SHEET)
            if (candidates.none { it.mappable } && usableHeaderSheets(candidates).isEmpty()) {
                return XlsxSheetCandidatesResult.Failure(XlsxError.NO_SHEET)
            }
            XlsxSheetCandidatesResult.Success(candidates)
        } catch (_: Exception) {
            // Seam throws ExcelReaderException/IOException on unreadable input.
            XlsxSheetCandidatesResult.Failure(XlsxError.UNREADABLE)
        }
    }

    fun mappableSheets(candidates: List<SheetCandidate>): List<SheetCandidate> =
        candidates.filter { it.mappable }

    fun usableHeaderSheets(candidates: List<SheetCandidate>): List<SheetCandidate> =
        candidates.filter { candidate ->
            candidate.headerRow.count { JsCompat.trimJs(it).isNotEmpty() } >= 3
        }

    // validateColumnMapping needs date + description + amount on distinct
    // in-range columns, so a sheet with <3 headers can never validate.
    fun isSheetManuallyMappable(candidate: SheetCandidate): Boolean =
        candidate.headerRow.size >= 3

    fun needsSheetPicker(candidates: List<SheetCandidate>): Boolean =
        mappableSheets(candidates).size > 1

    fun defaultSheetCandidate(candidates: List<SheetCandidate>): SheetCandidate? {
        val mappable = mappableSheets(candidates)
        if (mappable.isNotEmpty()) return mappable[0]
        val usable = usableHeaderSheets(candidates)
        return usable.firstOrNull()
    }

    fun initialColumnDraft(headerRow: List<String>): ColumnMappingDraft {
        val mapping = StatementTable.mapStatementHeaders(headerRow)
            ?: return ColumnMappingDraft.EMPTY
        return ColumnMappingDraft(
            dateCol = mapping.dateCol,
            descriptionCol = mapping.descriptionCol,
            debitCol = mapping.debitCol,
            creditCol = mapping.creditCol,
            signedAmountCol = mapping.signedAmountCol,
            balanceCol = mapping.balanceCol,
        )
    }

    fun assignColumnToRole(
        draft: ColumnMappingDraft,
        role: ColumnRole,
        col: Int?,
    ): ColumnMappingDraft {
        var next = draft
        if (col != null) {
            for (other in ColumnRole.ALL) {
                if (other != role && next[other] == col) next = next.withRole(other, null)
            }
        }
        return next.withRole(role, col)
    }

    fun validateColumnMapping(
        headerRow: List<String>,
        draft: ColumnMappingDraft,
    ): ColumnMappingValidation {
        val date = draft.dateCol
            ?: return ColumnMappingValidation.Invalid(ColumnMappingError.MISSING_DATE)
        val description = draft.descriptionCol
            ?: return ColumnMappingValidation.Invalid(ColumnMappingError.MISSING_DESCRIPTION)
        if (draft.debitCol == null && draft.creditCol == null && draft.signedAmountCol == null) {
            return ColumnMappingValidation.Invalid(ColumnMappingError.MISSING_AMOUNT)
        }
        val assigned = ColumnRole.ALL.mapNotNull { draft[it] }
        for (col in assigned) {
            // Int is always an integer in Kotlin; only the JS range check remains.
            if (col < 0 || col >= headerRow.size) {
                return ColumnMappingValidation.Invalid(ColumnMappingError.OUT_OF_RANGE)
            }
        }
        if (assigned.toSet().size != assigned.size) {
            return ColumnMappingValidation.Invalid(ColumnMappingError.DUPLICATE_COLUMN)
        }
        if (draft.signedAmountCol != null && (draft.debitCol != null || draft.creditCol != null)) {
            return ColumnMappingValidation.Invalid(ColumnMappingError.CONFLICTING_AMOUNT)
        }
        return ColumnMappingValidation.Valid(
            StatementHeaderMapping(
                dateCol = date,
                descriptionCol = description,
                debitCol = draft.debitCol,
                creditCol = draft.creditCol,
                balanceCol = draft.balanceCol,
                signedAmountCol = draft.signedAmountCol,
            ),
        )
    }

    private val CANONICAL_HEADERS: Map<ColumnRole, String> = mapOf(
        ColumnRole.DATE_COL to "Date",
        ColumnRole.DESCRIPTION_COL to "Description",
        ColumnRole.DEBIT_COL to "Debit",
        ColumnRole.CREDIT_COL to "Credit",
        ColumnRole.SIGNED_AMOUNT_COL to "Amount",
        ColumnRole.BALANCE_COL to "Balance",
    )

    private fun csvEscape(field: String): String {
        val needsQuotes = field.any { it == '"' || it == ',' || it == '\r' || it == '\n' }
        return if (needsQuotes) "\"" + field.replace("\"", "\"\"") + "\"" else field
    }

    fun parseStatementCsvWithMapping(
        csvText: String,
        draft: ColumnMappingDraft,
    ): ParseStatementResult? {
        val table = StatementTable.parseCsvText(csvText)
        if (table.isEmpty()) return null
        val validated = validateColumnMapping(table[0], draft)
        if (validated is ColumnMappingValidation.Invalid) return null
        val mapping = (validated as ColumnMappingValidation.Valid).mapping
        val headerRow = table[0].mapIndexed { i, _ ->
            var canonical: String? = null
            for (role in ColumnRole.ALL) {
                if (mapping.colFor(role) == i) {
                    val header = CANONICAL_HEADERS[role]
                    if (header != null) {
                        canonical = header
                        break
                    }
                }
            }
            canonical ?: "Column${i + 1}"
        }
        val rebuilt = (listOf(headerRow) + table.drop(1))
            .map { row -> row.map { csvEscape(it) }.joinToString(",") }
            .joinToString("\n")
        return StatementTable.parseStatementCsv(rebuilt)
    }
}
