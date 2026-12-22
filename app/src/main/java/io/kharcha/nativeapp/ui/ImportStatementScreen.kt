package io.kharcha.nativeapp.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.IOException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.ColumnMappingError
import io.kharcha.logic.ColumnMappingValidation
import io.kharcha.logic.ColumnRole
import io.kharcha.logic.StatementSheetPick
import io.kharcha.logic.StatementTable
import io.kharcha.logic.StatementVerdict
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.KharchaStatTile
import io.kharcha.nativeapp.ui.design.MoneyText

/** MIME types offered to the system file picker (same set as the JS route). */
private val STATEMENT_MIME_TYPES = arrayOf(
    "text/csv",
    "text/comma-separated-values",
    "text/plain",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.ms-excel",
    "application/pdf",
)

private fun queryDisplayName(context: Context, uri: Uri): String? = try {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    }
} catch (_: Exception) {
    null
}

private fun queryFileSize(context: Context, uri: Uri): Long? = try {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.SIZE)
        if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) cursor.getLong(index) else null
    }
} catch (_: Exception) {
    null
}

@Composable
fun ImportStatementRoute(
    repository: KharchaRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    val viewModel: ImportStatementViewModel = viewModel(factory = importStatementViewModelFactory(repository))
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var launchError by remember { mutableStateOf<String?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = queryDisplayName(context, uri) ?: uri.lastPathSegment
            val size = queryFileSize(context, uri)
            if (size != null && size > STATEMENT_MAX_BYTES) {
                viewModel.rejectFileTooLarge(name)
            } else {
                viewModel.pickFile(name) {
                    // Providers that report no size still get a hard read cap.
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: throw IOException("Could not open the selected file.")
                    stream.use { readStatementBytes(it) }
                }
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        launchError?.let { message ->
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                MessageCard(title = "Could not open file picker", message = message, isError = true)
            }
        }
        ImportStatementScreen(
            state = state,
            onPick = {
                try {
                    launchError = null
                    launcher.launch(STATEMENT_MIME_TYPES)
                } catch (_: ActivityNotFoundException) {
                    launchError = "No file picker app is available on this device."
                }
            },
            onSelectSheet = viewModel::selectSheet,
            onActiveRoleChange = viewModel::setActiveColumnRole,
            onAssignColumn = viewModel::assignColumn,
            onApplyMapping = viewModel::applyColumnMapping,
            onBankNameChange = viewModel::onBankNameChange,
            onAccountMaskChange = viewModel::onAccountMaskChange,
            onToggleRow = viewModel::toggleRow,
            onStartFix = viewModel::startFix,
            onFixDraftChange = viewModel::updateFixDraft,
            onSaveFix = viewModel::saveFix,
            onCancelFix = viewModel::cancelFix,
            onImportFixedRows = viewModel::importFixedRows,
            onCommit = viewModel::commit,
            onBack = onBack,
            modifier = Modifier.weight(1f),
            stealth = stealth,
        )
    }
}

@Composable
fun ImportStatementScreen(
    state: ImportStatementUiState,
    onPick: () -> Unit,
    onSelectSheet: (io.kharcha.logic.SheetCandidate) -> Unit,
    onActiveRoleChange: (ColumnRole) -> Unit,
    onAssignColumn: (Int) -> Unit,
    onApplyMapping: () -> Unit,
    onBankNameChange: (String) -> Unit,
    onAccountMaskChange: (String) -> Unit,
    onToggleRow: (Int) -> Unit,
    onStartFix: (Int) -> Unit,
    onFixDraftChange: (StatementRowFix) -> Unit,
    onSaveFix: () -> Unit,
    onCancelFix: () -> Unit,
    onImportFixedRows: () -> Unit,
    onCommit: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    val parsed = state.parsed
    val fixedParsed = state.fixedParsed ?: parsed
    val preview = state.preview
    val selectedCandidate = state.sheetCandidates?.firstOrNull { it.name == state.selectedSheetName }
    val columnDraft = state.columnDraft
    val showColumnPicker = selectedCandidate != null && columnDraft != null && !selectedCandidate.mappable
    val columnValidation = if (selectedCandidate != null && columnDraft != null) {
        StatementSheetPick.validateColumnMapping(selectedCandidate.headerRow, columnDraft)
    } else {
        null
    }
    val unrecognized = parsed != null && parsed.header == null && !showColumnPicker
    val displayRows = remember(fixedParsed, preview) {
        if (fixedParsed == null || preview == null) emptyList() else statementDisplayRows(fixedParsed, preview)
    }
    val fixCounts = statementFixCounts(fixedParsed, preview)
    val rejectedRows = remember(displayRows) {
        displayRows.filter { it.entry.verdict == StatementVerdict.REJECTED }
    }
    val importableRows = remember(displayRows) {
        displayRows.filter { it.entry.verdict != StatementVerdict.REJECTED }
    }
    var visibleLimit by remember(state.fileName, state.selectedSheetName, state.parsed) {
        mutableIntStateOf(MAX_RENDERED_ROWS)
    }
    val visibleRejected = rejectedRows.take(visibleLimit)
    val visibleImportable = importableRows.take(visibleLimit)
    val hiddenRejected = rejectedRows.size - visibleRejected.size
    val hiddenImportable = importableRows.size - visibleImportable.size
    val hiddenTotal = hiddenRejected + hiddenImportable
    val ticked = tickedNewCount(preview, state.unticked)
    val done = state.done

    // Numbered stepper: only the steps that are actually on screen take a number.
    val hasSheetStep = shouldShowSheetPicker(state.sheetCandidates) && state.sheetCandidates != null
    val hasReviewSteps = preview != null && parsed != null
    var stepCursor = 0
    val fileStep = ++stepCursor
    val sheetStep = if (hasSheetStep) ++stepCursor else 0
    val columnStep = if (showColumnPicker) ++stepCursor else 0
    val accountStep = if (hasReviewSteps) ++stepCursor else 0
    val reviewStep = if (hasReviewSteps) ++stepCursor else 0
    val importStep = if (hasReviewSteps) ++stepCursor else 0

    LazyColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                    Text("Back")
                }
                Text(text = "Import statement", style = MaterialTheme.typography.headlineMedium)
            }
        }

        if (done != null) {
            item(key = "done") {
                KharchaCard {
                    KharchaSectionHeader(title = "Import complete")
                    Text(
                        text = buildString {
                            append("Imported ${done.inserted}")
                            append(" · skipped ${done.skippedDuplicates} duplicates")
                            if (done.rowErrors > 0) append(" · ${done.rowErrors} failed")
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.sizeIn(minHeight = 8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KharchaStatTile(
                            label = "Imported",
                            value = done.inserted.toString(),
                            modifier = Modifier.weight(1f),
                        )
                        KharchaStatTile(
                            label = "Skipped",
                            value = done.skippedDuplicates.toString(),
                            modifier = Modifier.weight(1f),
                        )
                        KharchaStatTile(
                            label = "Failed",
                            value = done.rowErrors.toString(),
                            accent = if (done.rowErrors > 0) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.sizeIn(minHeight = 8.dp))
                    Button(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                        Text("Done")
                    }
                }
            }
        }
        // Post-import parity with the JS row-fix flow: keep the review (and the
        // "Import fixed rows" queue) reachable while rejected or queued rows remain.
        state.fixedImportNotice?.let { notice ->
            item(key = "fixed-import-notice") {
                Text(
                    text = notice,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        if (done == null || rejectedRows.isNotEmpty() || state.pendingFixedRows.isNotEmpty()) {
            item(key = "pick") {
                KharchaCard {
                    KharchaSectionHeader(title = "$fileStep. Statement file")
                    Button(
                        onClick = onPick,
                        enabled = !state.picking,
                        modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                    ) {
                        Text(
                            when {
                                state.picking -> "Reading file…"
                                parsed != null -> "Choose a different file"
                                else -> "Choose statement file"
                            },
                        )
                    }
                    if (state.fileName.isNotEmpty()) {
                        Text(
                            text = state.fileName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            state.pickError?.let { message ->
                item(key = "pick-error") {
                    MessageCard(title = "Couldn't read that file", message = message, isError = true)
                }
            }
            if (state.showPdfGuidance) {
                item(key = "pdf") {
                    MessageCard(
                        title = "PDF not supported yet",
                        message = "PDF statements aren't supported yet — export a CSV from your bank app instead, then import it here.",
                        isError = true,
                    )
                }
            }

            if (hasSheetStep) {
                item(key = "sheets") {
                    KharchaCard {
                        KharchaSectionHeader(title = "$sheetStep. Sheet")
                        state.sheetCandidates.forEach { candidate ->
                            val selected = candidate.name == state.selectedSheetName
                            val manuallyMappable = StatementSheetPick.isSheetManuallyMappable(candidate)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = manuallyMappable) { onSelectSheet(candidate) }
                                    .sizeIn(minHeight = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = if (selected) "✓" else "○",
                                    modifier = Modifier
                                        .widthIn(min = 20.dp)
                                        .clearAndSetSemantics {},
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = candidate.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (manuallyMappable) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                    Text(
                                        text = when {
                                            candidate.mappable -> "${candidate.dataRows} rows"
                                            manuallyMappable -> "Columns not recognised — map them below"
                                            else -> "Not enough columns"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showColumnPicker) {
                item(key = "columns") {
                    KharchaCard {
                        KharchaSectionHeader(
                            title = "$columnStep. Map columns — ${selectedCandidate.name.uppercase()}",
                        )
                        Text(
                            text = "This sheet's headers weren't recognised. Tap a field, then tap its column.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ColumnRole.ALL.forEach { role ->
                                val col = columnDraft[role]
                                val assignedHeader = col?.let {
                                    selectedCandidate.headerRow.getOrNull(it)?.trim().orEmpty()
                                        .ifEmpty { "Column ${it + 1}" }
                                }
                                KharchaPill(
                                    text = if (assignedHeader != null) "${columnRoleLabel(role)}: $assignedHeader"
                                    else columnRoleLabel(role),
                                    selected = role == state.activeColumnRole,
                                    selectable = true,
                                    onClick = { onActiveRoleChange(role) },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            selectedCandidate.headerRow.forEachIndexed { index, header ->
                                val assignedRole = ColumnRole.ALL.firstOrNull { columnDraft[it] == index }
                                KharchaPill(
                                    text = header.trim().ifEmpty { "Column ${index + 1}" } +
                                        (assignedRole?.let { " · ${columnRoleLabel(it)}" } ?: ""),
                                    selected = assignedRole == state.activeColumnRole,
                                    selectable = true,
                                    onClick = { onAssignColumn(index) },
                                )
                            }
                        }
                        if (columnValidation is ColumnMappingValidation.Invalid) {
                            Text(
                                text = columnErrorLabel(columnValidation.error),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Button(
                            onClick = onApplyMapping,
                            enabled = columnValidation is ColumnMappingValidation.Valid,
                            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                        ) {
                            Text(if (state.appliedMapping != null) "Update preview" else "Preview with these columns")
                        }
                    }
                }
            }

            if (unrecognized) {
                item(key = "unrecognized") {
                    MessageCard(
                        title = "Couldn't recognise this file's columns",
                        message = "Expected a header row with Date, Description and Debit/Credit or Amount columns. Try exporting the statement as CSV from your bank again.",
                        isError = true,
                    )
                }
            }

            if (preview != null && parsed != null) {
                item(key = "account") {
                    KharchaCard {
                        KharchaSectionHeader(title = "$accountStep. Account (optional)")
                        OutlinedTextField(
                            value = state.bankNameInput,
                            onValueChange = onBankNameChange,
                            label = { Text("Bank name") },
                            placeholder = { Text("Optional — e.g. HDFC") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = state.accountMaskInput,
                            onValueChange = onAccountMaskChange,
                            label = { Text("Last digits of account") },
                            placeholder = { Text("1234") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                item(key = "summary") {
                    val rejectedSummary = statementRejectedSummary(fixedParsed ?: parsed, preview)
                    KharchaCard {
                        KharchaSectionHeader(title = "$reviewStep. Review")
                        Text(
                            text = "${fixCounts.ready} ready · ${fixCounts.needsFixing} needs fixing · ${fixCounts.duplicates} duplicates",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        if (rejectedSummary.isNotEmpty()) {
                            Text(
                                text = rejectedSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        state.fixNotice?.let { notice ->
                            Text(
                                text = notice,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                        if (parsed.truncated) {
                            Text(
                                text = "This file has more than ${StatementTable.MAX_CSV_ROWS} rows — only the first " +
                                    "${StatementTable.MAX_CSV_ROWS - 1} data rows were read. The rest were not imported.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Text(
                            text = "Duplicates are locked off. Fix a rejected row below to include it; dedupe re-runs when you tap Import.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (displayRows.isEmpty()) {
                    item(key = "no-rows") {
                        Text(
                            text = "No rows found in this file.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    if (rejectedRows.isNotEmpty()) {
                        item(key = "needs-fixing") {
                            NeedsFixingCard(
                                rows = visibleRejected,
                                totalCount = rejectedRows.size,
                                editingRow = state.editingRow,
                                fixDraft = state.fixDraft,
                                fixError = state.fixError,
                                onStartFix = onStartFix,
                                onFixDraftChange = onFixDraftChange,
                                onSaveFix = onSaveFix,
                                onCancelFix = onCancelFix,
                            )
                        }
                    }
                    items(visibleImportable, key = { it.entry.rowIndex }) { row ->
                        StatementRow(
                            row = row,
                            ticked = row.entry.rowIndex !in state.unticked,
                            onToggle = { onToggleRow(row.entry.rowIndex) },
                            stealth = stealth,
                        )
                    }
                    if (hiddenTotal > 0) {
                        item(key = "more-rows") {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Showing ${visibleRejected.size + visibleImportable.size} of ${displayRows.size} rows ($hiddenTotal more). Counts and import include every row.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val nextShown = minOf(rejectedRows.size, visibleLimit + MAX_RENDERED_ROWS) +
                                        minOf(importableRows.size, visibleLimit + MAX_RENDERED_ROWS)
                                    val showMoreCount = nextShown - (visibleRejected.size + visibleImportable.size)
                                    TextButton(
                                        onClick = { visibleLimit += MAX_RENDERED_ROWS },
                                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                                    ) {
                                        Text("Show $showMoreCount more")
                                    }
                                    TextButton(
                                        onClick = { visibleLimit = maxOf(rejectedRows.size, importableRows.size) },
                                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                                    ) {
                                        Text("Show all")
                                    }
                                }
                            }
                        }
                    } else if (visibleLimit > MAX_RENDERED_ROWS && maxOf(rejectedRows.size, importableRows.size) > MAX_RENDERED_ROWS) {
                        item(key = "collapse-rows") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Showing all ${displayRows.size} rows.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(
                                    onClick = { visibleLimit = MAX_RENDERED_ROWS },
                                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                                ) {
                                    Text("Show less")
                                }
                            }
                        }
                    }
                }
                item(key = "commit") {
                    KharchaCard {
                        KharchaSectionHeader(title = "$importStep. Import")
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (state.pendingFixedRows.isNotEmpty()) {
                                Button(
                                    onClick = onImportFixedRows,
                                    enabled = !state.committing,
                                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                                ) {
                                    Text(
                                        if (state.committing) {
                                            "Importing…"
                                        } else {
                                            "Import fixed rows (${state.pendingFixedRows.size})"
                                        },
                                    )
                                }
                            }
                            if (done == null) {
                                Button(
                                    onClick = onCommit,
                                    enabled = ticked > 0 && !state.committing,
                                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                                ) {
                                    Text(
                                        when {
                                            state.committing -> "Importing…"
                                            else -> "Import $ticked transaction${if (ticked == 1) "" else "s"}"
                                        },
                                    )
                                }
                            }
                            state.commitNotice?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            state.commitError?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }
        item(key = "bottom-space") { Spacer(Modifier.sizeIn(minHeight = 16.dp)) }
    }
}

private const val MAX_RENDERED_ROWS = 200

/**
 * Rejected rows with one inline editor at a time. Saving validates through
 * the same parser the import uses; a bad field keeps the row here with a
 * message, a good one moves it into the preview above.
 */
@Composable
private fun NeedsFixingCard(
    rows: List<StatementDisplayRow>,
    editingRow: Int?,
    fixDraft: StatementRowFix?,
    fixError: String?,
    onStartFix: (Int) -> Unit,
    onFixDraftChange: (StatementRowFix) -> Unit,
    onSaveFix: () -> Unit,
    onCancelFix: () -> Unit,
    totalCount: Int = rows.size,
    modifier: Modifier = Modifier,
) {
    KharchaCard(modifier = modifier) {
        KharchaSectionHeader(title = "Needs fixing", count = totalCount)
        Text(
            text = "These rows couldn't be read. Correct one and it joins the import.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        rows.forEach { row ->
            val index = row.entry.rowIndex
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "Row ${index + 1}", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "${rejectedReasonLabel(row.entry.reason)} · ${statementDateText(row)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (editingRow != index) {
                        TextButton(
                            onClick = { onStartFix(index) },
                            modifier = Modifier.sizeIn(minHeight = 48.dp),
                        ) { Text("Fix") }
                    }
                }
                if (editingRow == index && fixDraft != null) {
                    OutlinedTextField(
                        value = fixDraft.dateText,
                        onValueChange = { onFixDraftChange(fixDraft.copy(dateText = it)) },
                        label = { Text("Date") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = fixDraft.merchant,
                        onValueChange = { onFixDraftChange(fixDraft.copy(merchant = it)) },
                        label = { Text("Merchant") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = fixDraft.amountText,
                        onValueChange = { onFixDraftChange(fixDraft.copy(amountText = it)) },
                        label = { Text("Amount") },
                        placeholder = { Text("450.00 or -450.00") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = fixDraft.category,
                        onValueChange = { onFixDraftChange(fixDraft.copy(category = it)) },
                        label = { Text("Category") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (fixError != null) {
                        Text(
                            text = fixError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onSaveFix, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                            Text("Save fix")
                        }
                        TextButton(onClick = onCancelFix, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                            Text("Cancel")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatementRow(
    row: StatementDisplayRow,
    ticked: Boolean,
    onToggle: () -> Unit,
    stealth: Boolean,
    modifier: Modifier = Modifier,
) {
    val entry = row.entry
    val isNew = entry.verdict == StatementVerdict.NEW && entry.draft != null
    val label = statementVerdictLabel(entry)
    val rowLabel = statementRowLabel(row, ticked, stealth)
    KharchaCard(
        modifier = modifier,
        onClick = if (isNew) onToggle else null,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .sizeIn(minHeight = 48.dp)
                .semantics {
                    contentDescription = rowLabel
                    if (isNew) selected = ticked else disabled()
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = when {
                    !isNew -> ""
                    ticked -> "✓"
                    else -> "○"
                },
                modifier = Modifier
                    .widthIn(min = 20.dp)
                    .clearAndSetSemantics {},
                style = MaterialTheme.typography.titleMedium,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = statementMerchantText(row),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (isNew) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append(statementDateText(row))
                        row.entry.draft?.category?.let { append(" · ").append(it) }
                        append(" · ").append(label)
                        if (isNew) append(if (ticked) ", included" else ", excluded")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            StatementAmount(row = row, isNew = isNew, stealth = stealth)
        }
    }
}

/** Amount through [MoneyText] whenever a paise value exists, else the "—" placeholder. */
@Composable
private fun StatementAmount(row: StatementDisplayRow, isNew: Boolean, stealth: Boolean) {
    val color = if (isNew) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    val draft = row.entry.draft
    val paise = draft?.let { if (it.isIncome) it.amountPaise else -it.amountPaise }
        ?: row.sourceRow?.signedPaise
    if (paise != null && (draft != null || paise != 0L)) {
        MoneyText(
            paise = paise,
            stealth = stealth,
            showPlus = true,
            style = MaterialTheme.typography.bodyLarge,
            color = color,
        )
    } else {
        Text(
            text = "—",
            style = MaterialTheme.typography.bodyLarge,
            color = color,
        )
    }
}

@Composable
private fun MessageCard(title: String, message: String, isError: Boolean) {
    KharchaCard(
        containerColor = if (isError) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}
