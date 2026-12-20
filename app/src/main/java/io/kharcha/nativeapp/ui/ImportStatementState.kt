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

fun statementMerchantText(row: StatementDisplayRow): String =
    row.entry.draft?.merchant ?: row.sourceRow?.description ?: "Row ${row.entry.rowIndex + 1}"

fun statementAmountText(row: StatementDisplayRow): String {
    val draft = row.entry.draft
    if (draft != null) {
        return Money.formatPaise(if (draft.isIncome) draft.amountPaise else -draft.amountPaise, showPlus = true)
    }
    val signed = row.sourceRow?.signedPaise
    if (signed == null || signed == 0L) return "—"
    return Money.formatPaise(signed, showPlus = true)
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
    val parsed: ParseStatementResult? = null,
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
        return StatementPreview.buildStatementPreview(parsed, existing, previewOpts(state, now))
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
                parsed = parsed,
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
                    parsed = parsed,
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
            val next = state.copy(bankNameInput = value)
            next.copy(preview = state.parsed?.let { previewFor(next, it, existingTxs, nowMs()) })
        }
    }

    fun onAccountMaskChange(value: String) {
        val digits = value.filter { it.isDigit() }.take(4)
        _uiState.update { state ->
            val next = state.copy(accountMaskInput = digits)
            next.copy(preview = state.parsed?.let { previewFor(next, it, existingTxs, nowMs()) })
        }
    }

    fun toggleRow(rowIndex: Int) {
        _uiState.update { state ->
            val unticked = if (rowIndex in state.unticked) state.unticked - rowIndex else state.unticked + rowIndex
            state.copy(unticked = unticked)
        }
    }

    fun commit() {
        val state = _uiState.value
        val parsed = state.parsed ?: return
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
                    StatementPreview.buildStatementPreview(parsed, existing, previewOpts(current, now))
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
