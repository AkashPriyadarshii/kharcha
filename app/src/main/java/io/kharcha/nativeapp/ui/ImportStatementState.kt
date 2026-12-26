package io.kharcha.nativeapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.ColumnMappingDraft
import io.kharcha.logic.ColumnMappingError
import io.kharcha.logic.ColumnMappingValidation
import io.kharcha.logic.ColumnRole
import io.kharcha.logic.DraftTx
import io.kharcha.logic.Money
import io.kharcha.logic.ParseStatementResult
import io.kharcha.logic.PreviewExistingTx
import io.kharcha.logic.SheetCandidate
import io.kharcha.logic.StatementHeaderMapping
import io.kharcha.logic.StatementPreview
import io.kharcha.logic.StatementPreviewEntry
import io.kharcha.logic.StatementPreviewOpts
import io.kharcha.logic.StatementPreviewResult
import io.kharcha.logic.StatementRow
import io.kharcha.logic.StatementSheetPick
import io.kharcha.logic.StatementTable
import io.kharcha.logic.StatementVerdict
import io.kharcha.logic.XlsxError
import io.kharcha.logic.XlsxSheetCandidatesResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure helpers for the statement-import screen plus its ViewModel. The
 * parsing, preview, dedupe, sheet-pick and column-mapping rules live in the
 * ported logic module ([StatementTable], [StatementPreview],
 * [StatementSheetPick]); this file only sniffs the picked file, merges the
 * preview with rejected rows for display, and owns the pick -> preview ->
 * import flow. No Compose imports so every helper here is JVM-unit-testable.
 */

enum class StatementFileKind { CSV, SPREADSHEET, PDF }

private fun startsWith(bytes: ByteArray, prefix: String): Boolean {
    if (bytes.size < prefix.length) return false
    for (i in prefix.indices) if (bytes[i] != prefix[i].code.toByte()) return false
    return true
}

/**
 * Sniff CSV vs XLSX vs PDF from magic bytes first (a bank may name an XLSX
 * `.csv`), then the file name extension, defaulting to CSV like the JS route.
 */
fun sniffStatementFileKind(fileName: String?, bytes: ByteArray? = null): StatementFileKind {
    if (bytes != null) {
        if (startsWith(bytes, "%PDF")) return StatementFileKind.PDF
        if (bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            bytes[2] == 3.toByte() && bytes[3] == 4.toByte()
        ) {
            return StatementFileKind.SPREADSHEET
        }
    }
    val name = fileName.orEmpty().lowercase(Locale.ROOT)
    if (name.endsWith(".pdf")) return StatementFileKind.PDF
    if (name.endsWith(".xlsx") || name.endsWith(".xls")) return StatementFileKind.SPREADSHEET
    return StatementFileKind.CSV
}

/** Largest statement file the import screen accepts; bigger files are refused, never read. */
const val STATEMENT_MAX_BYTES: Long = 16L * 1024 * 1024

const val STATEMENT_TOO_LARGE_MESSAGE =
    "That file is larger than 16 MB. Choose a smaller statement, or export only the rows you need as CSV."

/** Thrown by [readStatementBytes] when a statement stream passes [STATEMENT_MAX_BYTES]. */
class StatementTooLargeException : Exception(STATEMENT_TOO_LARGE_MESSAGE)

/**
 * Reads a statement stream with a hard cap. The SAF size query refuses known
 * oversized files before any read; providers that report no size fall back to
 * this, so an unbounded file is refused instead of held in memory. The cap is
 * inclusive: exactly [maxBytes] is accepted.
 */
fun readStatementBytes(input: InputStream, maxBytes: Long = STATEMENT_MAX_BYTES): ByteArray {
    val out = ByteArrayOutputStream()
    val chunk = ByteArray(64 * 1024)
    while (true) {
        val n = input.read(chunk)
        if (n < 0) break
        out.write(chunk, 0, n)
        if (out.size().toLong() > maxBytes) throw StatementTooLargeException()
    }
    return out.toByteArray()
}

/** A preview verdict joined with the parsed source row it came from. */
data class StatementDisplayRow(val entry: StatementPreviewEntry, val sourceRow: StatementRow?)

/** Preview entries (in row order) followed by rows the CSV parser rejected. */
fun statementDisplayRows(
    parsed: ParseStatementResult,
    preview: StatementPreviewResult,
): List<StatementDisplayRow> {
    val sourceByIndex = parsed.rows.associateBy { it.rowIndex }
    val merged = preview.entries.map { StatementDisplayRow(it, sourceByIndex[it.rowIndex]) }.toMutableList()
    for (rejected in parsed.rejected) {
        merged.add(
            StatementDisplayRow(
                StatementPreviewEntry(
                    rowIndex = rejected.rowIndex,
                    dateMs = null,
                    draft = null,
                    verdict = StatementVerdict.REJECTED,
                    reason = rejected.reason,
                ),
                sourceRow = null,
            ),
        )
    }
    return merged.sortedBy { it.entry.rowIndex }
}

private val DUPLICATE_LABELS = mapOf(
    "duplicate-hash" to "Duplicate",
    "duplicate-reference" to "Duplicate",
    "duplicate-amount-date" to "Duplicate",
)

private val REJECTED_LABELS = mapOf(
    "bad-date" to "Bad date",
    "bad-date-format" to "Bad date",
    "no-description" to "No description",
    "bad-amount" to "Bad amount",
    "no-amount" to "No amount",
    "zero-amount" to "Zero amount",
)

fun rejectedReasonLabel(reason: String?): String = REJECTED_LABELS[reason] ?: "Rejected"

fun statementVerdictLabel(entry: StatementPreviewEntry): String = when (entry.verdict) {
    StatementVerdict.NEW -> "New"
    StatementVerdict.REJECTED -> rejectedReasonLabel(entry.reason)
    else -> DUPLICATE_LABELS[entry.verdict.wire] ?: "Duplicate"
}

/** Rejected rows from both the parser and the preview (JS `rejectedTotal`). */
fun statementRejectedTotal(parsed: ParseStatementResult, preview: StatementPreviewResult): Int =
    preview.rejectedCount + parsed.rejected.size

/** "Bad date ×2 · Bad amount ×1" for every rejected row, or "" when none. */
fun statementRejectedSummary(parsed: ParseStatementResult, preview: StatementPreviewResult): String {
    val counts = linkedMapOf<String, Int>()
    fun bump(label: String) {
        counts[label] = (counts[label] ?: 0) + 1
    }
    for (entry in preview.entries) if (entry.verdict == StatementVerdict.REJECTED) bump(rejectedReasonLabel(entry.reason))
    for (rejected in parsed.rejected) bump(rejectedReasonLabel(rejected.reason))
    return counts.entries.joinToString(" · ") { "${it.key} ×${it.value}" }
}

/** Rows that are new, have a draft, and are not unticked by the user. */
fun tickedNewCount(preview: StatementPreviewResult?, unticked: Set<Int>): Int =
    preview?.entries?.count {
        it.verdict == StatementVerdict.NEW && it.draft != null && it.rowIndex !in unticked
    } ?: 0

/** Honest counts for the review header: importable, still broken, deduped. */
data class StatementFixCounts(val ready: Int, val needsFixing: Int, val duplicates: Int)

fun statementFixCounts(
    parsed: ParseStatementResult?,
    preview: StatementPreviewResult?,
): StatementFixCounts {
    if (parsed == null || preview == null) return StatementFixCounts(0, 0, 0)
    return StatementFixCounts(
        ready = preview.newCount,
        needsFixing = preview.rejectedCount + parsed.rejected.size,
        duplicates = preview.duplicateCount,
    )
}

/**
 * One-line status after saving a fix, mirroring the JS row-fix flow's
 * announcement. A fixed row that deduped into the ledger is called out
 * instead of silently leaving the queue; a fix that made rows newly valid
 * points at the "Import fixed rows" action (the JS post-import branch);
 * otherwise the remaining rejects are counted from the fresh parse.
 */
fun statementFixNotice(
    parsed: ParseStatementResult,
    preview: StatementPreviewResult,
    fixedRowIndex: Int,
    newlyFixed: Int = 0,
): String {
    val entry = preview.entries.firstOrNull { it.rowIndex == fixedRowIndex }
    if (entry != null && entry.verdict != StatementVerdict.NEW && entry.verdict != StatementVerdict.REJECTED) {
        return "Row fixed, but it matches an existing transaction, so it stays excluded."
    }
    if (newlyFixed > 0) {
        val rows = if (newlyFixed == 1) "1 fixed row" else "$newlyFixed fixed rows"
        return "Row fixed. $rows ready — tap Import fixed rows."
    }
    return when (val remaining = preview.rejectedCount + parsed.rejected.size) {
        0 -> "All rejected rows now parse. Review the list and import."
        1 -> "Row fixed. 1 rejected row remains."
        else -> "Row fixed. $remaining rejected rows remain."
    }
}

/** Which inline-fix field a validation message belongs to. */
enum class RowFixField { DATE, MERCHANT, AMOUNT, CATEGORY }

/** Editable values for one rejected statement row (one editor at a time). */
data class StatementRowFix(
    val rowIndex: Int,
    val dateText: String = "",
    val merchant: String = "",
    val amountText: String = "",
    val category: String = "Other",
)

/** Outcome of checking a [StatementRowFix] against the same parsing the import uses. */
sealed interface RowFixValidation {
    data class Valid(val row: StatementRow, val dateMs: Long, val category: String) : RowFixValidation
    data class Invalid(val field: RowFixField, val message: String) : RowFixValidation
}

/** Minimal CSV escaping so an edited merchant/amount containing a comma stays one cell. */
private fun csvCell(value: String): String =
    if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
        "\"" + value.replace("\"", "\"\"") + "\""
    } else {
        value
    }

/**
 * Validate one fixed row by feeding it through [StatementTable] with the
 * same header shape the statement parser uses, then the date parser the
 * preview uses. Nothing is guessed: an unparseable field keeps the row
 * rejected with a message naming that field.
 */
fun validateRowFix(fix: StatementRowFix): RowFixValidation {
    val dateText = fix.dateText.trim()
    val merchant = fix.merchant.trim()
    val amountText = fix.amountText.trim()
    val category = fix.category.trim().ifEmpty { "Other" }
    if (dateText.isEmpty()) return RowFixValidation.Invalid(RowFixField.DATE, "Enter a date.")
    if (merchant.isEmpty()) return RowFixValidation.Invalid(RowFixField.MERCHANT, "Enter a merchant.")
    if (amountText.isEmpty()) return RowFixValidation.Invalid(RowFixField.AMOUNT, "Enter an amount.")

    val csv = "date,description,amount\n" +
        listOf(dateText, merchant, amountText).joinToString(",") { csvCell(it) }
    val parsed = StatementTable.parseStatementCsv(csv)
    val rejected = parsed.rejected.firstOrNull()
    if (rejected != null) {
        return when (rejected.reason) {
            "bad-date" -> RowFixValidation.Invalid(RowFixField.DATE, "Enter a date.")
            "no-description" -> RowFixValidation.Invalid(RowFixField.MERCHANT, "Enter a merchant.")
            else -> RowFixValidation.Invalid(
                RowFixField.AMOUNT,
                "Enter an amount like 450.00, -450.00 or 450 CR.",
            )
        }
    }
    val source = parsed.rows.firstOrNull()
        ?: return RowFixValidation.Invalid(RowFixField.AMOUNT, "Enter an amount like 450.00, -450.00 or 450 CR.")
    val dateMs = StatementPreview.parseStatementDateMs(source.dateRaw)
        ?: return RowFixValidation.Invalid(
            RowFixField.DATE,
            "Use a date like 12/03/2026, 2026-03-12 or 12 Mar 2026.",
        )
    val signed = source.signedPaise
        ?: return RowFixValidation.Invalid(RowFixField.AMOUNT, "Enter an amount like 450.00, -450.00 or 450 CR.")
    if (signed == 0L) return RowFixValidation.Invalid(RowFixField.AMOUNT, "Amount can't be zero.")
    return RowFixValidation.Valid(
        row = StatementRow(
            rowIndex = fix.rowIndex,
            dateRaw = dateText,
            description = merchant,
            debitPaise = null,
            creditPaise = null,
            signedPaise = signed,
            balancePaise = null,
        ),
        dateMs = dateMs,
        category = category,
    )
}

/** Only fixes that validate are applied; an invalid draft leaves the row rejected. */
private fun validFixMap(fixes: Map<Int, StatementRowFix>): Map<Int, RowFixValidation.Valid> =
    fixes.values.mapNotNull { fix ->
        (validateRowFix(fix) as? RowFixValidation.Valid)?.let { fix.rowIndex to it }
    }.toMap()

/**
 * The single source the preview and the import read: raw parse with every
 * valid fix substituted for its rejected row. Row order and total row count
 * are preserved, so dedupe sees the fixed values.
 */
fun applyRowFixes(
    parsed: ParseStatementResult,
    fixes: Map<Int, StatementRowFix>,
): ParseStatementResult {
    if (fixes.isEmpty()) return parsed
    val applied = validFixMap(fixes)
    if (applied.isEmpty()) return parsed
    val rows = (parsed.rows.filter { it.rowIndex !in applied } + applied.values.map { it.row })
        .sortedBy { it.rowIndex }
    val rejected = parsed.rejected.filter { it.rowIndex !in applied }
    return parsed.copy(rows = rows, rejected = rejected)
}

/**
 * Content key for the fixed-row diff: the fields a CSV fix can change. The
 * preview-only fields (category, note, bank) are assigned later, and balance
 * is not part of the JS parsed-row key either.
 */
private fun statementRowKey(row: StatementRow): List<Any?> =
    listOf(row.dateRaw, row.description, row.signedPaise, row.debitPaise, row.creditPaise)

/**
 * Rows present in [after] beyond the multiset of rows in [before], in [after]
 * order. Port of the JS `newlyValidRowsAfterFix`: once rows were imported, the
 * already-valid rows of the fixed source are in the ledger, so re-importing
 * the whole fixed parse would duplicate them. A multiset diff yields exactly
 * the rows a fix made valid (a fix that legitimately duplicates an existing
 * row still counts the new copy once).
 */
fun newlyValidRowsAfterFix(before: ParseStatementResult, after: ParseStatementResult): List<StatementRow> {
    val remaining = HashMap<List<Any?>, Int>()
    for (row in before.rows) {
        val key = statementRowKey(row)
        remaining[key] = (remaining[key] ?: 0) + 1
    }
    val newly = mutableListOf<StatementRow>()
    for (row in after.rows) {
        val key = statementRowKey(row)
        val count = remaining[key] ?: 0
        if (count > 0) remaining[key] = count - 1 else newly.add(row)
    }
    return newly
}

/** Carry the edited category into the preview drafts (counts are unaffected). */
fun applyFixCategories(
    preview: StatementPreviewResult,
    fixes: Map<Int, StatementRowFix>,
): StatementPreviewResult {
    if (fixes.isEmpty()) return preview
    val categories = validFixMap(fixes).mapValues { it.value.category }
    if (categories.isEmpty()) return preview
    val entries = preview.entries.map { entry ->
        val category = categories[entry.rowIndex]
        val draft = entry.draft
        if (category != null && draft != null) entry.copy(draft = draft.copy(category = category)) else entry
    }
    return preview.copy(entries = entries)
}

/** Plain signed rupee text for the amount field (no symbol/grouping), or "" when unknown. */
fun statementAmountInput(paise: Long?): String {
    if (paise == null) return ""
    val abs = kotlin.math.abs(paise)
    val rem = (abs % 100).toInt()
    val decimals = if (rem == 0) "" else "." + rem.toString().padStart(2, '0')
    return (if (paise < 0) "-" else "") + (abs / 100) + decimals
}

/**
 * Prefill the inline editor: a row the parser rejected has no [StatementRow],
 * so its raw cells are recovered from the CSV text by replaying the parser's
 * non-empty-row indexing; a row the preview rejected keeps its source values.
 */
fun statementRowFixDraft(
    row: StatementDisplayRow,
    parsed: ParseStatementResult? = null,
    csvText: String = "",
): StatementRowFix {
    val index = row.entry.rowIndex
    val source = row.sourceRow
    if (source != null) {
        return StatementRowFix(
            rowIndex = index,
            dateText = source.dateRaw,
            merchant = source.description,
            amountText = statementAmountInput(
                source.signedPaise ?: source.creditPaise ?: source.debitPaise?.let { -it },
            ),
        )
    }
    val header = parsed?.header
    if (header == null || csvText.isEmpty()) return StatementRowFix(index)
    val table = StatementTable.parseCsvText(csvText)
    val raw = table.drop(1)
        .filterNot { cells -> cells.all { it.trim().isEmpty() } }
        .getOrNull(index)
        ?: return StatementRowFix(index)
    fun cell(col: Int?): String = col?.let { raw.getOrNull(it) }?.trim().orEmpty()
    val debit = cell(header.debitCol)
    val credit = cell(header.creditCol)
    val signed = cell(header.signedAmountCol)
    val amount = when {
        signed.isNotEmpty() -> signed
        credit.isNotEmpty() -> credit
        debit.isNotEmpty() -> debit
        else -> ""
    }
    return StatementRowFix(
        rowIndex = index,
        dateText = cell(header.dateCol),
        merchant = cell(header.descriptionCol),
        amountText = amount,
    )
}

fun statementMerchantText(row: StatementDisplayRow): String =
    row.entry.draft?.merchant ?: row.sourceRow?.description ?: "Row ${row.entry.rowIndex + 1}"

const val STATEMENT_STEALTH_MASK = "••••"

/**
 * Row amount for text/accessibility surfaces. Stealth hides real money but
 * keeps the "—" placeholder, mirroring the JS `amountText`.
 */
fun statementAmountText(row: StatementDisplayRow, stealth: Boolean = false): String {
    val draft = row.entry.draft
    if (draft != null) {
        if (stealth) return STATEMENT_STEALTH_MASK
        return Money.formatPaise(if (draft.isIncome) draft.amountPaise else -draft.amountPaise, showPlus = true)
    }
    val signed = row.sourceRow?.signedPaise
    if (signed == null || signed == 0L) return "—"
    if (stealth) return STATEMENT_STEALTH_MASK
    return Money.formatPaise(signed, showPlus = true)
}

/**
 * TalkBack label for one row: merchant, date, amount, verdict. New rows add
 * "included"/"excluded" so the tick state is audible; duplicates and rejects
 * are locked and say nothing extra. Mirrors the JS `rowLabel`.
 */
fun statementRowLabel(row: StatementDisplayRow, ticked: Boolean, stealth: Boolean = false): String {
    val isNew = row.entry.verdict == StatementVerdict.NEW && row.entry.draft != null
    val suffix = when {
        !isNew -> ""
        ticked -> ", included"
        else -> ", excluded"
    }
    return "${statementMerchantText(row)}, ${statementDateText(row)}, " +
        "${statementAmountText(row, stealth)}, ${statementVerdictLabel(row.entry)}$suffix"
}

private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

fun statementDateText(row: StatementDisplayRow, zoneId: ZoneId = ZoneId.systemDefault()): String {
    val dateMs = row.entry.dateMs
    if (dateMs != null) {
        return Instant.ofEpochMilli(dateMs).atZone(zoneId).toLocalDate().format(DATE_FORMAT)
    }
    return row.sourceRow?.dateRaw ?: "—"
}

fun columnRoleLabel(role: ColumnRole): String = when (role) {
    ColumnRole.DATE_COL -> "Date"
    ColumnRole.DESCRIPTION_COL -> "Description"
    ColumnRole.DEBIT_COL -> "Debit"
    ColumnRole.CREDIT_COL -> "Credit"
    ColumnRole.SIGNED_AMOUNT_COL -> "Signed amount"
    ColumnRole.BALANCE_COL -> "Balance (optional)"
}

fun columnErrorLabel(error: ColumnMappingError): String = when (error) {
    ColumnMappingError.MISSING_DATE -> "Pick a Date column."
    ColumnMappingError.MISSING_DESCRIPTION -> "Pick a Description column."
    ColumnMappingError.MISSING_AMOUNT -> "Pick a Debit, Credit, or Signed amount column."
    ColumnMappingError.CONFLICTING_AMOUNT -> "Use either Debit/Credit columns or a Signed amount column, not both."
    ColumnMappingError.DUPLICATE_COLUMN -> "Each column can be used only once."
    ColumnMappingError.OUT_OF_RANGE -> "That column is no longer in this sheet — pick another."
}

fun assignColumn(draft: ColumnMappingDraft, role: ColumnRole, col: Int?): ColumnMappingDraft =
    StatementSheetPick.assignColumnToRole(draft, role, col)

/** Sheets the picker can actually select: recognised or manually mappable. */
fun selectableSheetCount(candidates: List<SheetCandidate>): Int =
    candidates.count { it.mappable || StatementSheetPick.isSheetManuallyMappable(it) }

fun shouldShowSheetPicker(candidates: List<SheetCandidate>?): Boolean =
    candidates != null && selectableSheetCount(candidates) > 1

fun storedToPreviewExisting(tx: StoredTransaction): PreviewExistingTx = PreviewExistingTx(
    id = tx.id,
    amountPaise = tx.amountPaise,
    isIncome = tx.isIncome,
    category = tx.category,
    paymentMethod = tx.paymentMethod,
    merchant = tx.merchant,
    note = tx.note,
    upiRef = tx.upiRef,
    timestampMs = tx.timestampMs,
    isDeleted = tx.isDeleted,
)

/**
 * One preview draft as the row the repository inserts. Mirrors the JS
 * `addManualBatch` mapping: statement reference doubles as `note` and
 * `upiRef`, sender is `STATEMENT_IMPORT`, and `contentHash` is the manual
 * placeholder "0" (dedupe already ran in the preview; the DB unique-hash
 * index intentionally does not apply).
 */
fun draftToStoredTransaction(draft: DraftTx): StoredTransaction {
    val note = draft.note?.trim()?.takeIf { it.isNotEmpty() }
    return StoredTransaction(
        id = 0L,
        amountPaise = draft.amountPaise,
        merchant = draft.merchant,
        category = draft.category,
        isIncome = draft.isIncome,
        upiRef = note,
        balancePaise = null,
        accountMask = draft.accountMask?.trim()?.takeIf { it.isNotEmpty() },
        bankName = draft.bankName?.trim()?.takeIf { it.isNotEmpty() },
        needsReview = false,
        paymentMethod = "CASH",
        note = note,
        sender = "STATEMENT_IMPORT",
        timestampMs = draft.timestampMs,
        contentHash = "0",
        isDeleted = false,
    )
}

data class ImportDone(val inserted: Int, val skippedDuplicates: Int, val rowErrors: Int)

data class ImportStatementUiState(
    val picking: Boolean = false,
    val fileName: String = "",
    val csvText: String = "",
    /** Raw parse: never mutated by fixes, so rejected rows stay visible. */
    val parsed: ParseStatementResult? = null,
    /** Raw parse with every valid fix applied; preview and import read this. */
    val fixedParsed: ParseStatementResult? = null,
    val rowFixes: Map<Int, StatementRowFix> = emptyMap(),
    val editingRow: Int? = null,
    val fixDraft: StatementRowFix? = null,
    val fixError: String? = null,
    val fixNotice: String? = null,
    /** Rows a saved fix made newly valid: the "Import fixed rows" queue. */
    val pendingFixedRows: List<StatementRow> = emptyList(),
    val fixedImportNotice: String? = null,
    val preview: StatementPreviewResult? = null,
    val pickError: String? = null,
    val showPdfGuidance: Boolean = false,
    val sheetCandidates: List<SheetCandidate>? = null,
    val selectedSheetName: String? = null,
    val columnDraft: ColumnMappingDraft? = null,
    val activeColumnRole: ColumnRole = ColumnRole.DATE_COL,
    val appliedMapping: StatementHeaderMapping? = null,
    val bankNameInput: String = "",
    val accountMaskInput: String = "",
    val unticked: Set<Int> = emptySet(),
    val committing: Boolean = false,
    val commitError: String? = null,
    val commitNotice: String? = null,
    val done: ImportDone? = null,
    val nowMs: Long = 0L,
) {
    val bankName: String? get() = bankNameInput.trim().ifEmpty { null }
    val accountMask: String? get() = accountMaskInput.filter { it.isDigit() }.take(4).ifEmpty { null }
}

private data class InsertOutcome(val inserted: Int, val errors: List<String>)

private const val NO_SHEET_MESSAGE =
    "That spreadsheet has no readable sheet. Try the sheet with your statement rows, or export a CSV instead."
private const val UNREADABLE_SHEET_MESSAGE =
    "That spreadsheet could not be read. It may be corrupt or password-protected — export a CSV instead."

class ImportStatementViewModel(
    private val repository: KharchaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ImportStatementUiState())
    val uiState: StateFlow<ImportStatementUiState> = _uiState.asStateFlow()

    /** Existing ledger rows, cached for the bank/mask re-preview; re-read at commit. */
    private var existingTxs: List<PreviewExistingTx> = emptyList()

    private fun previewOpts(state: ImportStatementUiState, now: Long) = StatementPreviewOpts(
        bankName = state.bankName,
        accountMask = state.accountMask,
        nowMs = now,
    )

    private fun previewFor(
        state: ImportStatementUiState,
        parsed: ParseStatementResult,
        existing: List<PreviewExistingTx>,
        now: Long,
    ): StatementPreviewResult? {
        if (parsed.header == null) return null
        val built = StatementPreview.buildStatementPreview(parsed, existing, previewOpts(state, now))
        return applyFixCategories(built, state.rowFixes)
    }

    private suspend fun loadExisting(): List<PreviewExistingTx> = withContext(ioDispatcher) {
        repository.liveTransactions().map(::storedToPreviewExisting)
    }

    /**
     * Read the picked document off the main thread and route it by sniffed
     * kind. [readBytes] is supplied by the screen (SAF ContentResolver);
     * a read failure surfaces as [ImportStatementUiState.pickError].
     */
    fun pickFile(fileName: String?, readBytes: () -> ByteArray) {
        if (_uiState.value.picking) return
        _uiState.update { it.copy(picking = true, pickError = null, showPdfGuidance = false) }
        viewModelScope.launch {
            try {
                val bytes = withContext(ioDispatcher) { readBytes() }
                when (sniffStatementFileKind(fileName, bytes)) {
                    StatementFileKind.PDF -> _uiState.update {
                        it.clearParsed(fileName.orEmpty()).copy(picking = false, showPdfGuidance = true)
                    }
                    StatementFileKind.SPREADSHEET -> parseWorkbook(fileName.orEmpty(), bytes)
                    StatementFileKind.CSV -> {
                        _uiState.update {
                            it.copy(
                                sheetCandidates = null,
                                selectedSheetName = null,
                                columnDraft = null,
                                appliedMapping = null,
                            )
                        }
                        applyParsedText(fileName.orEmpty(), String(bytes, Charsets.UTF_8))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.clearParsed("").copy(
                        picking = false,
                        pickError = e.message ?: "Could not read that file.",
                    )
                }
            }
        }
    }

    /**
     * Refuse a file the SAF size query already knows is over the import cap,
     * without opening or reading it.
     */
    fun rejectFileTooLarge(fileName: String?) {
        _uiState.update {
            it.clearParsed(fileName.orEmpty()).copy(picking = false, pickError = STATEMENT_TOO_LARGE_MESSAGE)
        }
    }

    private suspend fun parseWorkbook(fileName: String, bytes: ByteArray) {
        when (val listed = withContext(ioDispatcher) { StatementSheetPick.listXlsxSheetCandidates(bytes) }) {
            is XlsxSheetCandidatesResult.Failure -> _uiState.update {
                it.clearParsed("").copy(
                    picking = false,
                    pickError = if (listed.error == XlsxError.NO_SHEET) NO_SHEET_MESSAGE else UNREADABLE_SHEET_MESSAGE,
                )
            }
            is XlsxSheetCandidatesResult.Success -> {
                val default = StatementSheetPick.defaultSheetCandidate(listed.candidates)
                if (default == null) {
                    _uiState.update {
                        it.clearParsed("").copy(picking = false, pickError = NO_SHEET_MESSAGE)
                    }
                    return
                }
                _uiState.update {
                    it.copy(
                        sheetCandidates = listed.candidates,
                        selectedSheetName = default.name,
                        columnDraft = StatementSheetPick.initialColumnDraft(default.headerRow),
                        activeColumnRole = ColumnRole.DATE_COL,
                        appliedMapping = null,
                    )
                }
                applyParsedText(fileName, default.csvText)
            }
        }
    }

    private suspend fun applyParsedText(fileName: String, text: String) {
        val parsed = withContext(ioDispatcher) { StatementTable.parseStatementCsv(text) }
        val existing = loadExisting()
        existingTxs = existing
        val now = nowMs()
        _uiState.update { state ->
            val next = state.copy(
                picking = false,
                csvText = text,
                parsed = parsed,
                fixedParsed = parsed,
                rowFixes = emptyMap(),
                editingRow = null,
                fixDraft = null,
                fixError = null,
                fixNotice = null,
                pendingFixedRows = emptyList(),
                fixedImportNotice = null,
                fileName = fileName,
                unticked = emptySet(),
                done = null,
                commitError = null,
                commitNotice = null,
                nowMs = now,
            )
            next.copy(preview = previewFor(next, parsed, existing, now))
        }
    }

    fun selectSheet(candidate: SheetCandidate) {
        val state = _uiState.value
        if (!StatementSheetPick.isSheetManuallyMappable(candidate)) return
        if (candidate.name == state.selectedSheetName) return
        _uiState.update {
            it.copy(
                selectedSheetName = candidate.name,
                columnDraft = StatementSheetPick.initialColumnDraft(candidate.headerRow),
                activeColumnRole = ColumnRole.DATE_COL,
                appliedMapping = null,
            )
        }
        viewModelScope.launch { applyParsedText(state.fileName, candidate.csvText) }
    }

    fun setActiveColumnRole(role: ColumnRole) {
        _uiState.update { it.copy(activeColumnRole = role) }
    }

    fun assignColumn(col: Int) {
        _uiState.update { state ->
            val draft = state.columnDraft ?: return@update state
            val current = draft[state.activeColumnRole]
            state.copy(columnDraft = assignColumn(draft, state.activeColumnRole, if (current == col) null else col))
        }
    }

    fun applyColumnMapping() {
        val state = _uiState.value
        val candidate = state.sheetCandidates?.firstOrNull { it.name == state.selectedSheetName } ?: return
        val draft = state.columnDraft ?: return
        val validated = StatementSheetPick.validateColumnMapping(candidate.headerRow, draft)
        if (validated !is ColumnMappingValidation.Valid) return
        viewModelScope.launch {
            val parsed = withContext(ioDispatcher) {
                StatementSheetPick.parseStatementCsvWithMapping(candidate.csvText, draft)
            } ?: return@launch
            val existing = loadExisting()
            existingTxs = existing
            val now = nowMs()
            _uiState.update { current ->
                val next = current.copy(
                    appliedMapping = validated.mapping,
                    csvText = candidate.csvText,
                    parsed = parsed,
                    fixedParsed = parsed,
                    rowFixes = emptyMap(),
                    editingRow = null,
                    fixDraft = null,
                    fixError = null,
                    fixNotice = null,
                    pendingFixedRows = emptyList(),
                    fixedImportNotice = null,
                    unticked = emptySet(),
                    done = null,
                    commitError = null,
                    commitNotice = null,
                    nowMs = now,
                )
                next.copy(preview = previewFor(next, parsed, existing, now))
            }
        }
    }

    fun onBankNameChange(value: String) {
        _uiState.update { state ->
            val next = state.copy(bankNameInput = value, fixNotice = null)
            next.copy(preview = (state.fixedParsed ?: state.parsed)?.let { previewFor(next, it, existingTxs, nowMs()) })
        }
    }

    fun onAccountMaskChange(value: String) {
        val digits = value.filter { it.isDigit() }.take(4)
        _uiState.update { state ->
            val next = state.copy(accountMaskInput = digits, fixNotice = null)
            next.copy(preview = (state.fixedParsed ?: state.parsed)?.let { previewFor(next, it, existingTxs, nowMs()) })
        }
    }

    fun toggleRow(rowIndex: Int) {
        _uiState.update { state ->
            val unticked = if (rowIndex in state.unticked) state.unticked - rowIndex else state.unticked + rowIndex
            // Unticking means "do not import": drop the row from the fixed-row
            // queue so "Import fixed rows" can never bypass the tick state.
            val pending = if (rowIndex in unticked) {
                state.pendingFixedRows.filterNot { it.rowIndex == rowIndex }
            } else {
                state.pendingFixedRows
            }
            state.copy(unticked = unticked, pendingFixedRows = pending)
        }
    }

    /** Open the inline editor for one rejected row, prefilled from its source cells. */
    fun startFix(rowIndex: Int) {
        val state = _uiState.value
        val parsed = state.fixedParsed ?: state.parsed ?: return
        val preview = state.preview ?: return
        val row = statementDisplayRows(parsed, preview)
            .firstOrNull { it.entry.rowIndex == rowIndex && it.entry.verdict == StatementVerdict.REJECTED }
            ?: return
        _uiState.update {
            it.copy(
                editingRow = rowIndex,
                fixDraft = statementRowFixDraft(row, state.parsed, state.csvText),
                fixError = null,
                fixNotice = null,
            )
        }
    }

    fun updateFixDraft(draft: StatementRowFix) {
        _uiState.update {
            if (it.fixDraft == null) it else it.copy(fixDraft = draft, fixError = null, fixNotice = null)
        }
    }

    fun cancelFix() {
        _uiState.update { it.copy(editingRow = null, fixDraft = null, fixError = null, fixNotice = null) }
    }

    /**
     * Save one fix: an invalid draft keeps the row rejected with a field
     * message; a valid one joins the fixed parse, and the preview (with
     * dedupe) is rebuilt so the row moves into the importable counts.
     */
    fun saveFix() {
        val state = _uiState.value
        val draft = state.fixDraft ?: return
        val parsed = state.parsed ?: return
        when (val checked = validateRowFix(draft)) {
            is RowFixValidation.Invalid -> _uiState.update {
                it.copy(fixError = checked.message, fixNotice = null)
            }
            is RowFixValidation.Valid -> {
                val beforeParsed = state.fixedParsed ?: parsed
                val fixes = state.rowFixes + (draft.rowIndex to draft)
                val fixedParsed = applyRowFixes(parsed, fixes)
                // Post-import parity: queue exactly the rows this fix made
                // valid so they import in one action, never a full re-import.
                val newlyFixed = newlyValidRowsAfterFix(beforeParsed, fixedParsed)
                val now = nowMs()
                _uiState.update { current ->
                    val next = current.copy(
                        rowFixes = fixes,
                        fixedParsed = fixedParsed,
                        editingRow = null,
                        fixDraft = null,
                        fixError = null,
                        pendingFixedRows = (current.pendingFixedRows + newlyFixed).distinctBy { it.rowIndex },
                        fixedImportNotice = null,
                        unticked = current.unticked - draft.rowIndex,
                        nowMs = now,
                    )
                    val preview = previewFor(next, fixedParsed, existingTxs, now)
                    next.copy(
                        preview = preview,
                        fixNotice = preview?.let {
                            statementFixNotice(fixedParsed, it, draft.rowIndex, newlyFixed.size)
                        },
                    )
                }
            }
        }
    }

    /**
     * Import exactly the queued fixed rows ("Import fixed rows"): a fresh
     * preview over only those rows dedupes against the live ledger, so the
     * already-imported source can never be re-imported. The queue is cleared
     * once the rows are in the ledger (or already were).
     */
    fun importFixedRows() {
        val state = _uiState.value
        val pending = state.pendingFixedRows
        if (pending.isEmpty() || state.committing) return
        val parsed = state.fixedParsed ?: state.parsed ?: return
        _uiState.update { it.copy(committing = true, commitError = null, fixedImportNotice = null) }
        viewModelScope.launch {
            try {
                val existing = loadExisting()
                existingTxs = existing
                val now = nowMs()
                val current = _uiState.value
                val pendingIndexes = pending.map { it.rowIndex }.toSet()
                val pendingParsed = parsed.copy(
                    rows = parsed.rows.filter { it.rowIndex in pendingIndexes },
                    rejected = emptyList(),
                )
                val recomputed = withContext(ioDispatcher) {
                    applyFixCategories(
                        StatementPreview.buildStatementPreview(pendingParsed, existing, previewOpts(current, now)),
                        current.rowFixes,
                    )
                }
                val drafts = recomputed.entries
                    .filter { it.verdict == StatementVerdict.NEW && it.draft != null }
                    .mapNotNull { it.draft }
                if (drafts.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            committing = false,
                            pendingFixedRows = emptyList(),
                            fixedImportNotice = "Those fixed rows are already in your ledger — nothing to import.",
                        )
                    }
                    return@launch
                }
                val outcome = withContext(ioDispatcher) { insertHonestly(drafts.map(::draftToStoredTransaction)) }
                // Rebuild the preview against the live ledger so imported rows
                // stop showing as new; a failed refresh keeps the old preview.
                val refreshed = try {
                    val refreshedExisting = loadExisting()
                    existingTxs = refreshedExisting
                    withContext(ioDispatcher) {
                        applyFixCategories(
                            StatementPreview.buildStatementPreview(
                                parsed,
                                refreshedExisting,
                                previewOpts(current, nowMs()),
                            ),
                            current.rowFixes,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                _uiState.update {
                    it.copy(
                        committing = false,
                        // Keep the queue only when nothing was written, so a retry cannot double-book.
                        pendingFixedRows = if (outcome.inserted == 0) it.pendingFixedRows else emptyList(),
                        fixedImportNotice = if (outcome.inserted > 0) {
                            "Imported ${outcome.inserted} fixed " + (if (outcome.inserted == 1) "row." else "rows.")
                        } else {
                            null
                        },
                        preview = refreshed ?: it.preview,
                        commitError = if (outcome.errors.isEmpty()) {
                            null
                        } else {
                            outcome.errors.take(8).joinToString("\n") +
                                if (outcome.errors.size > 8) "\n…and ${outcome.errors.size - 8} more." else ""
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(committing = false, commitError = e.message ?: "Import failed. Nothing was added.")
                }
            }
        }
    }

    fun commit() {
        val state = _uiState.value
        val parsed = state.fixedParsed ?: state.parsed ?: return
        if (state.committing) return
        _uiState.update { it.copy(committing = true, commitError = null, commitNotice = null) }
        viewModelScope.launch {
            try {
                // Re-dedupe against the live ledger at tap time so rows booked
                // while the preview sat open drop out instead of double-booking.
                val existing = loadExisting()
                existingTxs = existing
                val now = nowMs()
                val current = _uiState.value
                val recomputed = withContext(ioDispatcher) {
                    applyFixCategories(
                        StatementPreview.buildStatementPreview(parsed, existing, previewOpts(current, now)),
                        current.rowFixes,
                    )
                }
                val unticked = current.unticked
                val drafts = recomputed.entries
                    .filter { it.verdict == StatementVerdict.NEW && it.draft != null && it.rowIndex !in unticked }
                    .mapNotNull { it.draft }
                if (drafts.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            committing = false,
                            commitNotice = "All ticked rows are already in your ledger — nothing to import.",
                        )
                    }
                    return@launch
                }
                val rows = drafts.map(::draftToStoredTransaction)
                val outcome = withContext(ioDispatcher) { insertHonestly(rows) }
                val done = ImportDone(outcome.inserted, recomputed.duplicateCount, outcome.errors.size)
                _uiState.update {
                    it.copy(
                        committing = false,
                        done = if (outcome.inserted > 0) done else null,
                        pendingFixedRows = if (outcome.inserted > 0) emptyList() else it.pendingFixedRows,
                        fixedImportNotice = null,
                        commitError = if (outcome.errors.isEmpty()) {
                            null
                        } else {
                            outcome.errors.take(8).joinToString("\n") +
                                if (outcome.errors.size > 8) "\n…and ${outcome.errors.size - 8} more." else ""
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(committing = false, commitError = e.message ?: "Import failed. Nothing was added.")
                }
            }
        }
    }

    /**
     * Batch insert is one DB transaction: on failure nothing was written, so
     * retrying row by row cannot double-book. Per-row retry keeps one bad row
     * from hiding every good one and reports each failure honestly.
     */
    private fun insertHonestly(rows: List<StoredTransaction>): InsertOutcome {
        if (rows.isEmpty()) return InsertOutcome(0, emptyList())
        return try {
            val ids = repository.insertTransactions(rows)
            InsertOutcome(ids.count { it > 0L }, emptyList())
        } catch (_: Exception) {
            var inserted = 0
            val errors = mutableListOf<String>()
            rows.forEachIndexed { index, row ->
                try {
                    val ids = repository.insertTransactions(listOf(row))
                    if (ids.isNotEmpty() && ids.first() > 0L) inserted += 1
                    else errors += "Row ${index + 1} (${row.merchant}): not saved."
                } catch (e: Exception) {
                    errors += "Row ${index + 1} (${row.merchant}): ${e.message ?: "insert failed"}"
                }
            }
            InsertOutcome(inserted, errors)
        }
    }
}

private fun ImportStatementUiState.clearParsed(fileName: String) = copy(
    parsed = null,
    fixedParsed = null,
    csvText = "",
    rowFixes = emptyMap(),
    editingRow = null,
    fixDraft = null,
    fixError = null,
    fixNotice = null,
    pendingFixedRows = emptyList(),
    fixedImportNotice = null,
    preview = null,
    fileName = fileName,
    unticked = emptySet(),
    done = null,
    commitError = null,
    commitNotice = null,
    sheetCandidates = null,
    selectedSheetName = null,
    columnDraft = null,
    appliedMapping = null,
)

fun importStatementViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { ImportStatementViewModel(repository) }
