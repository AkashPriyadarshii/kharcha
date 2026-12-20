package io.kharcha.nativeapp.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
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

@Composable
fun ImportStatementRoute(
    repository: KharchaRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: ImportStatementViewModel = viewModel(factory = importStatementViewModelFactory(repository))
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = queryDisplayName(context, uri) ?: uri.lastPathSegment
            viewModel.pickFile(name) {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
            }
        }
    }

    ImportStatementScreen(
        state = state,
        onPick = { launcher.launch(STATEMENT_MIME_TYPES) },
        onSelectSheet = viewModel::selectSheet,
        onActiveRoleChange = viewModel::setActiveColumnRole,
        onAssignColumn = viewModel::assignColumn,
        onApplyMapping = viewModel::applyColumnMapping,
        onBankNameChange = viewModel::onBankNameChange,
        onAccountMaskChange = viewModel::onAccountMaskChange,
        onToggleRow = viewModel::toggleRow,
        onCommit = viewModel::commit,
        onBack = onBack,
        modifier = modifier,
    )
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
    onCommit: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val parsed = state.parsed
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
    val displayRows = remember(parsed, preview) {
        if (parsed == null || preview == null) emptyList() else statementDisplayRows(parsed, preview)
    }
    val ticked = tickedNewCount(preview, state.unticked)
    val done = state.done

    LazyColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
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
                Text(text = "Import statement", style = MaterialTheme.typography.headlineSmall)
            }
        }

        if (done != null) {
            item(key = "done") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = buildString {
                                append("Imported ${done.inserted}")
                                append(" · skipped ${done.skippedDuplicates} duplicates")
                                if (done.rowErrors > 0) append(" · ${done.rowErrors} failed")
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Button(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                            Text("Done")
                        }
                    }
                }
            }
        } else {
            item(key = "pick") {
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
            }
            if (state.fileName.isNotEmpty()) {
                item(key = "file-name") {
                    Text(
                        text = state.fileName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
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

            if (shouldShowSheetPicker(state.sheetCandidates) && state.sheetCandidates != null) {
                item(key = "sheets") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("SHEET", style = MaterialTheme.typography.labelMedium)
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
                                    Text(if (selected) "✓" else "○", modifier = Modifier.width(20.dp))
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
            }

            if (showColumnPicker && selectedCandidate != null && columnDraft != null) {
                item(key = "columns") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "MAP COLUMNS — ${selectedCandidate.name.uppercase()}",
                                style = MaterialTheme.typography.labelMedium,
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
                                    FilterChip(
                                        selected = role == state.activeColumnRole,
                                        onClick = { onActiveRoleChange(role) },
                                        label = {
                                            Text(
                                                if (assignedHeader != null) "${columnRoleLabel(role)}: $assignedHeader"
                                                else columnRoleLabel(role),
                                            )
                                        },
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                selectedCandidate.headerRow.forEachIndexed { index, header ->
                                    val assignedRole = ColumnRole.ALL.firstOrNull { columnDraft[it] == index }
                                    FilterChip(
                                        selected = assignedRole == state.activeColumnRole,
                                        onClick = { onAssignColumn(index) },
                                        label = {
                                            Text(
                                                header.trim().ifEmpty { "Column ${index + 1}" } +
                                                    (assignedRole?.let { " · ${columnRoleLabel(it)}" } ?: ""),
                                            )
                                        },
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
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("ACCOUNT (OPTIONAL)", style = MaterialTheme.typography.labelMedium)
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
                }
                item(key = "summary") {
                    val rejectedTotal = statementRejectedTotal(parsed, preview)
                    val rejectedSummary = statementRejectedSummary(parsed, preview)
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "${displayRows.size} rows · ${preview.newCount} new · ${preview.duplicateCount} duplicates · $rejectedTotal rejected",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            if (rejectedSummary.isNotEmpty()) {
                                Text(
                                    text = rejectedSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                text = "Duplicates and rejected rows are locked off. Dedupe re-runs when you tap Import.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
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
                    items(displayRows.take(MAX_RENDERED_ROWS), key = { it.entry.rowIndex }) { row ->
                        StatementRow(
                            row = row,
                            ticked = row.entry.rowIndex !in state.unticked,
                            onToggle = { onToggleRow(row.entry.rowIndex) },
                        )
                    }
                    if (displayRows.size > MAX_RENDERED_ROWS) {
                        item(key = "more-rows") {
                            Text(
                                text = "Showing first $MAX_RENDERED_ROWS of ${displayRows.size} rows. Counts and import include every row.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                item(key = "commit") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        item(key = "bottom-space") { Spacer(Modifier.sizeIn(minHeight = 16.dp)) }
    }
}

private const val MAX_RENDERED_ROWS = 200

@Composable
private fun StatementRow(
    row: StatementDisplayRow,
    ticked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entry = row.entry
    val isNew = entry.verdict == StatementVerdict.NEW && entry.draft != null
    val label = statementVerdictLabel(entry)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = isNew, onClick = onToggle)
            .sizeIn(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = when {
                !isNew -> ""
                ticked -> "✓"
                else -> "○"
            },
            modifier = Modifier.width(20.dp),
            style = MaterialTheme.typography.titleMedium,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = statementMerchantText(row),
                style = MaterialTheme.typography.bodyLarge,
                color = if (isNew) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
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
        Text(
            text = statementAmountText(row),
            style = MaterialTheme.typography.bodyLarge,
            color = if (isNew) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MessageCard(title: String, message: String, isError: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isError) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(text = message, style = MaterialTheme.typography.bodySmall)
        }
    }
}
