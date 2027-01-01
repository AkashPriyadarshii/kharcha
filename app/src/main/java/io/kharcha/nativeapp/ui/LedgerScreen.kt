package io.kharcha.nativeapp.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.data.DEFAULT_EXCHANGE_RATES
import io.kharcha.data.ExchangeRateStore
import io.kharcha.data.ExchangeRates
import io.kharcha.data.SettingsStore
import io.kharcha.engine.SoftDeleteOutcome
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.CornerBadgeInput
import io.kharcha.logic.CornerBadgeKind
import io.kharcha.logic.FilterableTransaction
import io.kharcha.logic.LedgerDayRow
import io.kharcha.logic.LedgerFilterId
import io.kharcha.logic.LedgerSortKey
import io.kharcha.logic.MerchantDisplay
import io.kharcha.logic.filterTransactions
import io.kharcha.logic.sortTransactions
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.MoneyText
import io.kharcha.nativeapp.ui.design.rememberReducedMotion
import io.kharcha.nativeapp.ui.icons.MerchantAvatarWithBadge
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Amounts render through the ported logic Money formatter (single source
// of truth for grouping/paise rules — no local reimplementation).

private val ledgerDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.forLanguageTag("en-IN"))

private fun formatDate(timestampMs: Long): String =
    Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault()).toLocalDate().format(ledgerDateFormatter)

private fun StoredTransaction.toFilterable(): FilterableTransaction = FilterableTransaction(
    id = id,
    merchant = merchant,
    category = category,
    amountPaise = amountPaise,
    isIncome = isIncome,
    paymentMethod = paymentMethod,
    needsReview = needsReview,
    isDeleted = isDeleted,
    timestampMs = timestampMs,
    note = note,
    upiRef = upiRef,
)

@Composable
fun LedgerRoute(
    repository: KharchaRepository,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
    initialFilter: String? = null,
    initialQuery: String? = null,
    initialCategory: String? = null,
    focusSearch: Boolean = false,
    onOpenUnsortedWalk: () -> Unit = {},
    settingsStore: SettingsStore? = null,
) {
    // Route args are parsed once per entry: chip, search text and category all
    // come from the deep link, and each is optional.
    val initial = remember(initialFilter, initialQuery, initialCategory) {
        parseInitialLedgerFilter(initialFilter, initialQuery, initialCategory)
    }
    val viewModel: LedgerViewModel = viewModel(factory = ledgerViewModelFactory(repository))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // The edit sheet offers the same merged registry as the Categories screen:
    // builtins with hidden flags applied plus accepted customs.
    val categoryStore = remember(settingsStore) { CategoriesStore(settingsStore) }
    val registry by remember(categoryStore) { categoryStore.registryFlow() }
        .collectAsStateWithLifecycle(initialValue = CategoryRegistryState())
    val categoryEntries = remember(registry) {
        mergeCategoryRegistry(registry.custom, registry.hiddenIds)
    }
    // Exchange rates feed the totals line: the aggregate is converted once in
    // convertedTotalsLabel, and with no saved rates the line is unchanged.
    val exchangeStore = remember(settingsStore) { ExchangeRateStore(settingsStore) }
    val exchangeRates by remember(exchangeStore) { exchangeStore.ratesFlow() }
        .collectAsStateWithLifecycle(initialValue = DEFAULT_EXCHANGE_RATES)
    // Coming back from the unsorted walk (or any stack screen) re-reads the
    // table; the ViewModel already refreshes once in init, so skip the first
    // resume instead of loading twice on entry.
    var resumedOnce by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (resumedOnce) viewModel.refresh() else resumedOnce = true
    }
    var showQuickAdd by rememberSaveable { mutableStateOf(false) }
    // Null when the editor is closed; the sheet is mounted only while a row is
    // selected for editing (same conditional-mount rule as quick add).
    var editTx by remember { mutableStateOf<StoredTransaction?>(null) }
    // The read view sits above the ledger (which stays composed, so filters
    // survive back); Edit from it hands the row to the sheet below.
    var detailTx by remember { mutableStateOf<StoredTransaction?>(null) }
    // One softDeleteAll transaction off the main thread: the engine reports
    // which ids really changed, so the success count and the single-level Undo
    // set only ever contain rows Undo can restore. Missing or already-deleted
    // ids are reported as failed, never silently counted as success. The
    // caller passes ids in visible-list order, so the report is deterministic.
    val onDeleteSelected: suspend (Set<Long>) -> BatchDeleteOutcome = { ids ->
        withContext(Dispatchers.IO) {
            try {
                batchDeleteOutcome(repository.softDeleteAll(ids.toList()))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The batch is one transaction: a throw means it rolled back,
                // so no id was deleted and none is offered to Undo.
                BatchDeleteOutcome(BatchDeleteResult(deleted = 0, failed = ids.size))
            }
        }
    }
    // Bulk category change keeps each row's merchant/note/income flag and only
    // swaps the category. PreservingReview is the editor-save policy: a bulk
    // category fix must not silently clear a pending review flag.
    val onSetCategory: suspend (List<StoredTransaction>, String) -> BatchCategoryResult =
        { rows, category ->
            withContext(Dispatchers.IO) {
                var updated = 0
                var failed = 0
                for (tx in rows) {
                    try {
                        val ok = repository.updateTransactionPreservingReview(
                            id = tx.id,
                            merchant = tx.merchant,
                            category = category,
                            note = tx.note,
                            isIncome = tx.isIncome,
                        )
                        if (ok) updated++ else failed++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed++
                    }
                }
                BatchCategoryResult(updated = updated, failed = failed)
            }
        }
    // Undo runs restoreTransaction per id; a false return means that id was not
    // a soft-deleted row, so it is reported as failed instead of retried blindly.
    val onRestoreDeleted: suspend (List<Long>) -> BatchRestoreResult = { ids ->
        withContext(Dispatchers.IO) {
            val restored = mutableListOf<Long>()
            val failed = mutableListOf<Long>()
            for (id in ids) {
                try {
                    if (repository.restoreTransaction(id)) restored += id else failed += id
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed += id
                }
            }
            BatchRestoreResult(restoredIds = restored, failedIds = failed)
        }
    }
    Box(modifier = modifier.fillMaxSize()) {
        LedgerScreen(
            uiState = uiState,
            onRefresh = viewModel::refresh,
            onAddClick = { showQuickAdd = true },
            onEditClick = { editTx = it },
            onOpenDetail = { detailTx = it },
            rates = exchangeRates,
            modifier = Modifier.fillMaxSize(),
            stealth = stealth,
            initialFilter = initial.filter,
            initialQuery = initial.query,
            initialCategory = initial.category,
            focusSearch = focusSearch,
            onDeleteSelected = onDeleteSelected,
            onRestoreDeleted = onRestoreDeleted,
            onSetCategory = onSetCategory,
            categoryEntries = categoryEntries,
            onOpenUnsortedWalk = onOpenUnsortedWalk,
        )
        detailTx?.let { detail ->
            TransactionDetailScreen(
                tx = detail,
                repository = repository,
                stealth = stealth,
                onBack = { detailTx = null },
                onEdit = {
                    detailTx = null
                    editTx = detail
                },
                onDeleted = {
                    detailTx = null
                    viewModel.refresh()
                },
                onDuplicated = { viewModel.refresh() },
            )
        }
    }
    editTx?.let { tx ->
        LedgerEditSheet(
            tx = tx,
            repository = repository,
            stealth = stealth,
            categoryEntries = categoryEntries,
            onDismiss = { editTx = null },
            onFinished = {
                editTx = null
                viewModel.refresh()
            },
        )
    }
    if (showQuickAdd) {
        QuickAddRoute(
            repository = repository,
            onDismiss = { showQuickAdd = false },
            onSaved = {
                showQuickAdd = false
                viewModel.refresh()
            },
        )
    }
}

/**
 * Maps the engine's honest soft-delete outcome onto the ledger's batch report:
 * only ids the database actually changed count as deleted (and only those are
 * offered to Undo); unchanged ids are reported as failed instead of inflating
 * the success count.
 */
fun batchDeleteOutcome(outcome: SoftDeleteOutcome): BatchDeleteOutcome =
    BatchDeleteOutcome(
        result = BatchDeleteResult(
            deleted = outcome.changedCount,
            failed = outcome.unchangedCount,
        ),
        deletedIds = outcome.deletedIds,
    )

private enum class LedgerBannerTone { NEUTRAL, PRIMARY, WARN }

private data class LedgerBanner(
    val message: String,
    val tone: LedgerBannerTone = LedgerBannerTone.NEUTRAL,
    val canUndo: Boolean = false,
)

@Composable
fun LedgerScreen(
    uiState: LedgerUiState,
    onRefresh: () -> Unit = {},
    onAddClick: () -> Unit = {},
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
    initialFilter: LedgerFilterId = LedgerFilterId.ALL,
    // Search text and exact category from a deep link (Insights drill-down);
    // both are neutral by default so existing callers are unchanged.
    initialQuery: String = "",
    initialCategory: String? = null,
    onEditClick: (StoredTransaction) -> Unit = {},
    // Normal row tap opens the read view; defaulting to the editor keeps any
    // caller that only wired onEditClick behaving as before.
    onOpenDetail: (StoredTransaction) -> Unit = onEditClick,
    // Exchange rates for the totals line (the aggregate is converted once).
    rates: ExchangeRates = DEFAULT_EXCHANGE_RATES,
    onDeleteSelected: suspend (Set<Long>) -> BatchDeleteOutcome = { ids ->
        BatchDeleteOutcome(BatchDeleteResult(deleted = 0, failed = ids.size))
    },
    onRestoreDeleted: suspend (List<Long>) -> BatchRestoreResult = { ids ->
        BatchRestoreResult(failedIds = ids)
    },
    onSetCategory: suspend (List<StoredTransaction>, String) -> BatchCategoryResult =
        { _, _ -> BatchCategoryResult(updated = 0, failed = 0) },
    categoryEntries: List<CategoryEntry> = CategoryRegistry.BUILTIN_CATEGORIES,
    focusSearch: Boolean = false,
    onOpenUnsortedWalk: () -> Unit = {},
) {
    val searchFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var focusSearchConsumed by rememberSaveable(focusSearch) { mutableStateOf(false) }
    LaunchedEffect(focusSearch, focusSearchConsumed) {
        if (focusSearch && !focusSearchConsumed) {
            focusSearchConsumed = true
            runCatching {
                searchFocusRequester.requestFocus()
                keyboardController?.show()
            }
        }
    }
    val transactions = uiState.transactions
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var activeFilter by rememberSaveable { mutableStateOf(initialFilter) }
    // Empty string is the saved form of "no category" (Bundle-friendly).
    var activeCategory by rememberSaveable { mutableStateOf(initialCategory.orEmpty()) }
    var sortKey by rememberSaveable { mutableStateOf(LedgerSortKey.NEWEST) }
    var sortMenuExpanded by remember { mutableStateOf(false) }

    // Keep saved filter state in sync only when route deep-link args genuinely change
    // (never overwrite user edits on rotation/recreation or tab re-entry).
    var lastAppliedQuery by rememberSaveable { mutableStateOf(initialQuery) }
    var lastAppliedFilter by rememberSaveable { mutableStateOf(initialFilter) }
    var lastAppliedCategory by rememberSaveable { mutableStateOf(initialCategory.orEmpty()) }
    LaunchedEffect(initialQuery) {
        if (initialQuery != lastAppliedQuery) {
            query = initialQuery
            lastAppliedQuery = initialQuery
        }
    }
    LaunchedEffect(initialFilter) {
        if (initialFilter != lastAppliedFilter) {
            activeFilter = initialFilter
            lastAppliedFilter = initialFilter
        }
    }
    LaunchedEffect(initialCategory) {
        val normalized = initialCategory.orEmpty()
        if (normalized != lastAppliedCategory) {
            activeCategory = normalized
            lastAppliedCategory = normalized
        }
    }

    // Selection lives outside the saved state: ids are cheap to re-derive and
    // must never survive a process restart pointing at rows that changed.
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    // Null = All months; otherwise "YYYY-MM" matching YearMonth.toString().
    var selectedMonth by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    // Bulk category change (picker + honest outcome) and the SAF CSV export.
    var categoryPickerOpen by remember { mutableStateOf(false) }
    var categoryApplying by remember { mutableStateOf(false) }
    var pendingCsv by remember { mutableStateOf<String?>(null) }
    // Single-level undo for the last batch: ids still restorable.
    var lastDeletedIds by remember { mutableStateOf<List<Long>>(emptyList()) }
    var restoring by remember { mutableStateOf(false) }
    // Single dismissible banner slot replaces five stacked status lines.
    var banner by remember { mutableStateOf<LedgerBanner?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val zone = remember { ZoneId.systemDefault() }
    val monthFormatter = remember { DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH) }
    val availableMonths = remember(transactions, zone) {
        transactions.map { tx ->
            Instant.ofEpochMilli(tx.timestampMs).atZone(zone).let { YearMonth.from(it) }
        }.distinct().sortedDescending()
    }
    val monthFilteredTransactions = remember(transactions, selectedMonth, zone) {
        val target = selectedMonth ?: return@remember transactions
        transactions.filter { tx ->
            Instant.ofEpochMilli(tx.timestampMs).atZone(zone)
                .let { YearMonth.from(it).toString() == target }
        }
    }
    // Search/chip/sort all go through the ported logic layer; this screen only
    // maps stored rows to its input shape and back to rows by id.
    val filterable = remember(monthFilteredTransactions) { monthFilteredTransactions.map { it.toFilterable() } }
    val filtered = remember(filterable, query, activeFilter, activeCategory) {
        filterTransactions(filterable, query, activeFilter, category = activeCategory.takeIf { it.isNotEmpty() })
    }
    val sorted = remember(filtered, sortKey) { sortTransactions(filtered, sortKey) }
    val byId = remember(transactions) { transactions.associateBy { it.id } }
    val visible = remember(sorted, byId) { sorted.mapNotNull { byId[it.id] } }
    // One list path: NEWEST groups by day, every other sort is flat.
    val rows = remember(sorted, sortKey) { ledgerDayRows(sorted, sortKey) }
    val totals = remember(filtered) { ledgerFilteredTotals(filtered) }
    val categoryOptions = remember(categoryEntries) {
        ledgerEditCategoryOptions(categoryEntries, current = "")
    }
    // Selected rows in pick order: the same list feeds the toolbar total, the
    // bulk category change and the CSV export.
    val selectedRows = remember(selectedIds, byId) { LedgerSelection.exportRows(selectedIds, byId) }
    val selectedNetPaise = remember(selectedRows) {
        selectedRows.sumOf { if (it.isIncome) it.amountPaise else -it.amountPaise }
    }
    // The one category every selected row shares, if any: the picker preselects it.
    val commonCategory = remember(selectedRows) {
        selectedRows.map { it.category }.distinct().singleOrNull()
    }

    val hasActiveFilters = hasActiveLedgerFilters(query, activeFilter, activeCategory) || selectedMonth != null
    val clearFilters: () -> Unit = {
        query = ""
        activeFilter = LedgerFilterId.ALL
        activeCategory = ""
        selectedMonth = null
    }
    val allFilteredSelected = isAllFilteredSelected(selectedIds, filtered)
    val exitSelection: () -> Unit = {
        selectionMode = false
        selectedIds = emptySet()
    }

    // Back leaves selection mode before it leaves the screen, but an open
    // dialog (or an in-flight category change) owns back first.
    BackHandler(
        enabled = selectionMode && !confirmBatchDelete && !categoryPickerOpen && !categoryApplying,
    ) { exitSelection() }

    // SAF CreateDocument for the selected rows' CSV (the Backup plain-export
    // pattern): the launcher owns the chosen file, the pending text waits for it.
    val csvExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        val csv = pendingCsv
        pendingCsv = null
        if (uri != null && csv != null) {
            scope.launch {
                try {
                    val bytes = csv.toByteArray(Charsets.UTF_8)
                    withContext(Dispatchers.IO) {
                        val stream = context.contentResolver.openOutputStream(uri)
                            ?: throw IllegalStateException("Could not open the chosen file for writing.")
                        stream.use { it.write(bytes) }
                    }
                    banner = LedgerBanner(
                        message = "Exported the selected transactions.",
                        tone = LedgerBannerTone.PRIMARY,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    banner = LedgerBanner(
                        message = e.message ?: "Couldn't export the selected transactions.",
                        tone = LedgerBannerTone.WARN,
                    )
                }
            }
        }
    }

    val applyCategory: (String) -> Unit = { category ->
        if (!categoryApplying && selectedIds.isNotEmpty()) {
            val rows = selectedRows
            scope.launch {
                categoryApplying = true
                val result = try {
                    onSetCategory(rows, category)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    BatchCategoryResult(updated = 0, failed = rows.size)
                }
                categoryApplying = false
                banner = LedgerBanner(
                    message = batchCategoryMessage(result),
                    tone = if (result.failed > 0) LedgerBannerTone.WARN else LedgerBannerTone.NEUTRAL,
                )
                categoryPickerOpen = false
                selectionMode = false
                selectedIds = emptySet()
                onRefresh()
            }
        }
    }

    val launchSelectedExport: () -> Unit = {
        if (selectedIds.isNotEmpty() && !stealth) {
            pendingCsv = ledgerCsv(selectedRows.map { it.toFilterable() })
            csvExportLauncher.launch("kharcha-selected.csv")
        }
    }

    // JS reconciles the selection whenever the filtered set changes, so a
    // hidden row can never be batch-deleted by accident.
    LaunchedEffect(filtered) {
        selectedIds = reconcileLedgerSelection(selectedIds, filtered)
        if (selectedIds.isEmpty()) {
            if (confirmBatchDelete) confirmBatchDelete = false
            if (selectionMode) selectionMode = false
        }
    }

    val trailingClear: (@Composable () -> Unit)? = if (query.isNotEmpty()) {
        {
            IconButton(
                onClick = { query = "" },
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = "Clear search" },
            ) {
                Icon(
                    imageVector = LedgerCloseIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    } else {
        null
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Text(
                text = "Ledger",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp)
                    .focusRequester(searchFocusRequester),
                placeholder = { Text(text = "Search merchant, category, ref…") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                trailingIcon = trailingClear,
            )
            if (selectionMode) {
                // Selection toolbar: replaces the filter/count/export rows while
                // selecting. Count and net stay stealth-aware; actions never
                // claim success before the repository reports it.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = LedgerSelection.countLabel(selectedIds.size),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    MoneyText(
                        paise = selectedNetPaise,
                        stealth = stealth,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = exitSelection,
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = "Close")
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    TextButton(
                        enabled = filtered.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        onClick = {
                            // Clearing everything leaves selection mode.
                            if (allFilteredSelected) {
                                exitSelection()
                            } else {
                                selectedIds = selectAllFiltered(filtered)
                            }
                        },
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = if (allFilteredSelected) "Clear all" else "Select all")
                    }
                    TextButton(
                        enabled = selectedIds.isNotEmpty() && !deleting,
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        onClick = { confirmBatchDelete = true },
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = "Delete")
                    }
                    TextButton(
                        enabled = selectedIds.isNotEmpty() && !categoryApplying,
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        onClick = { categoryPickerOpen = true },
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = "Category")
                    }
                    TextButton(
                        // A CSV of real amounts defeats privacy mode.
                        enabled = selectedIds.isNotEmpty() && !stealth,
                        contentPadding = PaddingValues(horizontal = 6.dp),
                        onClick = launchSelectedExport,
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = "Export CSV")
                    }
                }
            } else {
                val chipListState = rememberLazyListState()
                val reducedMotion = rememberReducedMotion()
                val bgColor = MaterialTheme.colorScheme.background
                Box(modifier = Modifier.fillMaxWidth()) {
                    LazyRow(
                        state = chipListState,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(end = 36.dp, top = 4.dp, bottom = 4.dp),
                    ) {
                        items(LedgerFilterChips, key = { it.id.name }) { chip ->
                            KharchaPill(
                                text = chip.label,
                                selected = activeFilter == chip.id,
                                selectable = true,
                                onClick = { activeFilter = chip.id },
                            )
                        }
                    }
                    if (chipListState.canScrollForward) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(Color.Transparent, bgColor.copy(alpha = 0.92f), bgColor),
                                    ),
                                )
                                .clickable {
                                    val target = (chipListState.firstVisibleItemIndex + 2)
                                        .coerceAtMost((LedgerFilterChips.size - 1).coerceAtLeast(0))
                                    scope.launch {
                                        if (reducedMotion) {
                                            chipListState.scrollToItem(target)
                                        } else {
                                            chipListState.animateScrollToItem(target)
                                        }
                                    }
                                }
                                .semantics { contentDescription = "More filters" }
                                .padding(start = 28.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            Icon(
                                imageVector = LedgerChevronRightIcon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
                if (availableMonths.size > 1) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 2.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        item(key = "month:all") {
                            KharchaPill(
                                text = "All months",
                                selected = selectedMonth == null,
                                selectable = true,
                                onClick = { selectedMonth = null },
                            )
                        }
                        items(availableMonths, key = { "month:$it" }) { ym ->
                            val key = ym.toString()
                            KharchaPill(
                                text = ym.format(monthFormatter),
                                selected = selectedMonth == key,
                                selectable = true,
                                onClick = { selectedMonth = key },
                            )
                        }
                    }
                }
                // The category filter has no chip in the row above (the filter
                // model is a fixed enum), so an active deep-link category gets
                // its own dismissible pill instead of an invisible filter.
                if (activeCategory.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KharchaPill(
                            text = "Category: $activeCategory · Clear",
                            selected = true,
                            onClick = { activeCategory = "" },
                        )
                    }
                }
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = when {
                            uiState.error != null -> "Unavailable"
                            uiState.isLoading && transactions.isEmpty() -> "Loading…"
                            else -> "${filtered.size} transaction${if (filtered.size == 1) "" else "s"}"
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .padding(end = 8.dp),
                    )
                    val extra = LocalKharchaExtraColors.current
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Compact circular hairline Select control keeps 360dp uncrowded;
                        // long-press on any row also enters selection mode.
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, extra.hairline),
                        ) {
                            IconButton(
                                onClick = { selectionMode = true },
                                modifier = Modifier
                                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                    .semantics { contentDescription = "Select transactions" },
                            ) {
                                Icon(
                                    imageVector = LedgerSelectIcon,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Box {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, extra.hairline),
                                onClick = { sortMenuExpanded = true },
                                modifier = Modifier.sizeIn(minHeight = 48.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = "Sort: ${ledgerSortLabel(sortKey)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Icon(
                                        imageVector = LedgerChevronRightIcon,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = sortMenuExpanded,
                                onDismissRequest = { sortMenuExpanded = false },
                            ) {
                                LedgerSortOrder.forEach { key ->
                                    DropdownMenuItem(
                                        text = { Text(text = ledgerSortLabel(key)) },
                                        onClick = {
                                            sortKey = key
                                            sortMenuExpanded = false
                                        },
                                        trailingIcon = if (key == sortKey) {
                                            {
                                                Icon(
                                                    imageVector = LedgerCheckIcon,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                    )
                                }
                            }
                        }
                        // A CSV of real amounts defeats privacy mode, so the
                        // export is off while amounts are hidden.
                        val exportEnabled = sorted.isNotEmpty() && !stealth
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, extra.hairline),
                        ) {
                            IconButton(
                                enabled = exportEnabled,
                                onClick = {
                                    if (!shareLedgerCsv(context, ledgerCsv(sorted), sorted.size)) {
                                        banner = LedgerBanner(
                                            message = "Couldn't open a share sheet for the CSV.",
                                            tone = LedgerBannerTone.WARN,
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                    .semantics {
                                        contentDescription = if (stealth) {
                                            "Export CSV hidden in stealth mode"
                                        } else {
                                            "Export CSV"
                                        }
                                    },
                            ) {
                                Icon(
                                    imageVector = LedgerExportIcon,
                                    contentDescription = null,
                                    tint = if (exportEnabled) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                    },
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (hasActiveFilters && filtered.isNotEmpty()) {
                Text(
                    text = convertedTotalsLabel(totals, rates, stealth),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            // The walk only makes sense over the review/unsorted slices, the
            // same condition as the JS ledger (activeFilter is the walk queue).
            if (activeFilter == LedgerFilterId.REVIEW || activeFilter == LedgerFilterId.UNSORTED) {
                TextButton(
                    onClick = onOpenUnsortedWalk,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = "Categorize walk ›")
                }
            }
            banner?.let { current ->
                val textColor = when (current.tone) {
                    LedgerBannerTone.WARN -> LocalKharchaExtraColors.current.warn
                    LedgerBannerTone.PRIMARY -> MaterialTheme.colorScheme.primary
                    LedgerBannerTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = current.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = textColor,
                            modifier = Modifier.weight(1f),
                        )
                        if (current.canUndo && lastDeletedIds.isNotEmpty()) {
                            TextButton(
                                enabled = !restoring,
                                onClick = {
                                    val ids = lastDeletedIds
                                    scope.launch {
                                        restoring = true
                                        val restored = try {
                                            onRestoreDeleted(ids)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            BatchRestoreResult(failedIds = ids)
                                        }
                                        restoring = false
                                        lastDeletedIds = restored.failedIds
                                        banner = LedgerBanner(
                                            message = batchRestoreMessage(restored),
                                            tone = if (restored.failedIds.isNotEmpty()) LedgerBannerTone.WARN
                                            else LedgerBannerTone.NEUTRAL,
                                            canUndo = restored.failedIds.isNotEmpty(),
                                        )
                                        onRefresh()
                                    }
                                },
                            ) {
                                Text(text = if (restoring) "Restoring…" else "Undo")
                            }
                        }
                        IconButton(
                            onClick = { banner = null },
                            modifier = Modifier
                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { contentDescription = "Dismiss message" },
                        ) {
                            Icon(
                                imageVector = LedgerCloseIcon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
            when {
                uiState.error != null -> KharchaEmptyState(
                    title = "Couldn't load transactions",
                    subtitle = errorSubtitle("Couldn't load transactions", uiState.error),
                    actionLabel = "Retry",
                    onAction = onRefresh,
                    modifier = Modifier.fillMaxWidth(),
                )
                uiState.isLoading && transactions.isEmpty() ->
                    // Loading reserves the empty-state footprint: no jump when rows land.
                    ExpressiveEmptyState(
                        title = "Loading transactions…",
                        message = "Transactions will appear here.",
                        modifier = Modifier.fillMaxWidth(),
                    )
                transactions.isEmpty() -> KharchaEmptyState(
                    title = "No transactions yet",
                    subtitle = "Transactions will appear here.",
                    actionLabel = "Add transaction",
                    onAction = onAddClick,
                    modifier = Modifier.fillMaxWidth(),
                )
                visible.isEmpty() -> KharchaEmptyState(
                    title = "No matching transactions",
                    subtitle = "Try adjusting your search or clearing active filters.",
                    actionLabel = if (hasActiveFilters) "Clear filters" else null,
                    onAction = if (hasActiveFilters) clearFilters else null,
                    modifier = Modifier.fillMaxWidth(),
                )
                else -> {
                    val groupedRows = remember(rows) { groupLedgerDayRows(rows) }
                    val extra = LocalKharchaExtraColors.current
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        // Bottom inset clears the FAB so the last row stays tappable.
                        contentPadding = PaddingValues(bottom = 104.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                    ) {
                        item(key = "kpi-strip") {
                            LedgerKpiStrip(
                                spentPaise = totals.spentPaise,
                                incomePaise = totals.incomePaise,
                                stealth = stealth,
                            )
                        }
                        groupedRows.forEach { group ->
                            group.header?.let { header ->
                                val dayInPaise = group.txs.sumOf {
                                    if (it.tx.isDeleted != true && it.tx.isIncome == true) it.tx.amountPaise else 0L
                                }
                                val dayOutPaise = group.txs.sumOf {
                                    if (it.tx.isDeleted != true && it.tx.isIncome != true) it.tx.amountPaise else 0L
                                }
                                stickyHeader(key = header.key) { _ ->
                                    LedgerDayHeader(
                                        label = ledgerDayDateLabel(header.dateMs),
                                        daySpendPaise = header.daySpendPaise,
                                        dayInPaise = dayInPaise,
                                        dayOutPaise = dayOutPaise,
                                        stealth = stealth,
                                    )
                                }
                            }
                            if (group.txs.isNotEmpty() && group.txs.size <= 30) {
                                item(key = "card:${group.key}") {
                                    val cardShape = RoundedCornerShape(18.dp)
                                    Surface(
                                        shape = cardShape,
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, extra.hairline),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 12.dp)
                                            .clip(cardShape),
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            group.txs.forEachIndexed { index, txRow ->
                                                val stored = byId[txRow.tx.id] ?: return@forEachIndexed
                                                SwipeableLedgerRow(
                                                    tx = stored,
                                                    stealth = stealth,
                                                    selected = stored.id in selectedIds,
                                                    selectionMode = selectionMode,
                                                    deleting = deleting,
                                                    showDivider = index < group.txs.lastIndex,
                                                    showDate = group.header == null,
                                                    inGroupedCard = true,
                                                    onSwipeDelete = {
                                                        val ids = setOf(stored.id)
                                                        scope.launch {
                                                            deleting = true
                                                            val outcome = try {
                                                                onDeleteSelected(ids)
                                                            } catch (e: CancellationException) {
                                                                throw e
                                                            } catch (_: Exception) {
                                                                BatchDeleteOutcome(BatchDeleteResult(deleted = 0, failed = 1))
                                                            }
                                                            deleting = false
                                                            lastDeletedIds = outcome.deletedIds
                                                            banner = LedgerBanner(
                                                                message = batchDeleteMessage(outcome.result),
                                                                tone = if (outcome.result.failed > 0) LedgerBannerTone.WARN
                                                                else LedgerBannerTone.NEUTRAL,
                                                                canUndo = outcome.deletedIds.isNotEmpty(),
                                                            )
                                                            onRefresh()
                                                        }
                                                    },
                                                    onClick = {
                                                        if (selectionMode) {
                                                            val next = LedgerSelection.toggle(selectedIds, stored.id)
                                                            selectedIds = next
                                                            // Emptying the selection leaves the mode.
                                                            if (next.isEmpty()) selectionMode = false
                                                        } else {
                                                            // Normal tap opens the read-only
                                                            // detail; its Edit action opens
                                                            // the editor. Selection mode keeps
                                                            // the row as a checkbox target.
                                                            onOpenDetail(stored)
                                                        }
                                                    },
                                                    onLongClick = {
                                                        // Long-press starts selection (combinedClickable).
                                                        selectionMode = true
                                                        selectedIds = LedgerSelection.add(selectedIds, stored.id)
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                group.txs.forEachIndexed { index, txRow ->
                                    val stored = byId[txRow.tx.id] ?: return@forEachIndexed
                                    item(key = "tx:${txRow.tx.id}") {
                                        SwipeableLedgerRow(
                                            tx = stored,
                                            stealth = stealth,
                                            selected = stored.id in selectedIds,
                                            selectionMode = selectionMode,
                                            deleting = deleting,
                                            showDivider = index < group.txs.lastIndex,
                                            showDate = group.header == null,
                                            onSwipeDelete = {
                                                val ids = setOf(stored.id)
                                                scope.launch {
                                                    deleting = true
                                                    val outcome = try {
                                                        onDeleteSelected(ids)
                                                    } catch (e: CancellationException) {
                                                        throw e
                                                    } catch (_: Exception) {
                                                        BatchDeleteOutcome(BatchDeleteResult(deleted = 0, failed = 1))
                                                    }
                                                    deleting = false
                                                    lastDeletedIds = outcome.deletedIds
                                                    banner = LedgerBanner(
                                                        message = batchDeleteMessage(outcome.result),
                                                        tone = if (outcome.result.failed > 0) LedgerBannerTone.WARN
                                                        else LedgerBannerTone.NEUTRAL,
                                                        canUndo = outcome.deletedIds.isNotEmpty(),
                                                    )
                                                    onRefresh()
                                                }
                                            },
                                            onClick = {
                                                if (selectionMode) {
                                                    val next = LedgerSelection.toggle(selectedIds, stored.id)
                                                    selectedIds = next
                                                    // Emptying the selection leaves the mode.
                                                    if (next.isEmpty()) selectionMode = false
                                                } else {
                                                    onOpenDetail(stored)
                                                }
                                            },
                                            onLongClick = {
                                                selectionMode = true
                                                selectedIds = LedgerSelection.add(selectedIds, stored.id)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = onAddClick,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shape = CircleShape,
            elevation = FloatingActionButtonDefaults.elevation(
                defaultElevation = 0.dp,
                pressedElevation = 0.dp,
                focusedElevation = 0.dp,
                hoveredElevation = 0.dp,
            ),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .semantics { contentDescription = "Add transaction" },
        ) {
            Text(text = "+", style = MaterialTheme.typography.headlineMedium)
        }
    }

    if (confirmBatchDelete) {
        AlertDialog(
            onDismissRequest = { confirmBatchDelete = false },
            title = { Text(text = "Delete transactions?") },
            text = {
                Text(
                    text = "Delete ${selectedIds.size} selected " +
                        "transaction${if (selectedIds.size == 1) "" else "s"}?",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        // Visible-list order keeps the delete/undo report stable;
                        // LinkedHashSet carries that order through the Set seam.
                        val ids = LinkedHashSet(
                            LedgerSelection.deleteOrder(selectedIds, visible.map { it.id }),
                        )
                        confirmBatchDelete = false
                        scope.launch {
                            deleting = true
                            val outcome = try {
                                onDeleteSelected(ids)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                BatchDeleteOutcome(BatchDeleteResult(deleted = 0, failed = ids.size))
                            }
                            deleting = false
                            lastDeletedIds = outcome.deletedIds
                            banner = LedgerBanner(
                                message = batchDeleteMessage(outcome.result),
                                tone = if (outcome.result.failed > 0) LedgerBannerTone.WARN
                                else LedgerBannerTone.NEUTRAL,
                                canUndo = outcome.deletedIds.isNotEmpty(),
                            )
                            selectedIds = emptySet()
                            selectionMode = false
                            onRefresh()
                        }
                    },
                ) {
                    Text(text = "Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchDelete = false }) {
                    Text(text = "Cancel")
                }
            },
        )
    }

    if (categoryPickerOpen) {
        AlertDialog(
            onDismissRequest = { if (!categoryApplying) categoryPickerOpen = false },
            title = { Text(text = "Set category") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Apply to ${selectedIds.size} selected " +
                            "transaction${if (selectedIds.size == 1) "" else "s"}.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (categoryApplying) {
                        Text(
                            text = "Applying…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        categoryOptions.forEach { name ->
                            KharchaPill(
                                text = name,
                                selected = name == commonCategory,
                                selectable = true,
                                enabled = !categoryApplying,
                                onClick = { applyCategory(name) },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !categoryApplying,
                    onClick = { categoryPickerOpen = false },
                ) {
                    Text(text = "Cancel")
                }
            },
        )
    }
}

private data class LedgerDayGroup(
    val key: String,
    val header: LedgerDayRow.Header?,
    val txs: List<LedgerDayRow.Tx>,
)

private fun groupLedgerDayRows(rows: List<LedgerDayRow>): List<LedgerDayGroup> {
    val groups = mutableListOf<LedgerDayGroup>()
    var currentHeader: LedgerDayRow.Header? = null
    var currentTxs = mutableListOf<LedgerDayRow.Tx>()
    fun flush() {
        if (currentHeader != null || currentTxs.isNotEmpty()) {
            val key = currentHeader?.key ?: "flat:${currentTxs.firstOrNull()?.tx?.id ?: 0L}"
            groups.add(LedgerDayGroup(key = key, header = currentHeader, txs = currentTxs))
            currentHeader = null
            currentTxs = mutableListOf()
        }
    }
    for (row in rows) {
        when (row) {
            is LedgerDayRow.Header -> {
                flush()
                currentHeader = row
            }
            is LedgerDayRow.Tx -> currentTxs.add(row)
        }
    }
    flush()
    return groups
}

private val LedgerChevronRightIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "LedgerChevronRight",
        defaultWidth = 16.dp,
        defaultHeight = 16.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(9f, 6f)
            lineTo(15f, 12f)
            lineTo(9f, 18f)
        }
    }.build()
}

private val LedgerExportIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "LedgerExport",
        defaultWidth = 20.dp,
        defaultHeight = 20.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(12f, 3f)
            lineTo(12f, 15f)
            moveTo(8f, 7f)
            lineTo(12f, 3f)
            lineTo(16f, 7f)
            moveTo(4f, 14f)
            lineTo(4f, 19f)
            quadTo(4f, 21f, 6f, 21f)
            lineTo(18f, 21f)
            quadTo(20f, 21f, 20f, 19f)
            lineTo(20f, 14f)
        }
    }.build()
}

private val LedgerCheckIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "LedgerCheck",
        defaultWidth = 20.dp,
        defaultHeight = 20.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(5f, 12.5f)
            lineTo(9.5f, 17f)
            lineTo(19f, 7.5f)
        }
    }.build()
}

private val LedgerCloseIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "LedgerClose",
        defaultWidth = 20.dp,
        defaultHeight = 20.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6f, 6f)
            lineTo(18f, 18f)
            moveTo(18f, 6f)
            lineTo(6f, 18f)
        }
    }.build()
}

private val LedgerSelectIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "LedgerSelect",
        defaultWidth = 20.dp,
        defaultHeight = 20.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(4f, 7f)
            lineTo(6.2f, 9.2f)
            lineTo(10f, 5.4f)
            moveTo(13f, 7.5f)
            lineTo(20f, 7.5f)
            moveTo(4f, 16.5f)
            lineTo(6.2f, 18.7f)
            lineTo(10f, 14.9f)
            moveTo(13f, 17f)
            lineTo(20f, 17f)
        }
    }.build()
}

/** Compact 2-up Spent / Money in KPI strip scrolled as the first LazyColumn item. */
@Composable
private fun LedgerKpiStrip(
    spentPaise: Long,
    incomePaise: Long,
    stealth: Boolean,
) {
    val extra = LocalKharchaExtraColors.current
    val cardShape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = cardShape,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, extra.hairline),
            modifier = Modifier.weight(1f),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Spent",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                MoneyText(
                    paise = spentPaise,
                    stealth = stealth,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Surface(
            shape = cardShape,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, extra.hairline),
            modifier = Modifier.weight(1f),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Money in",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                MoneyText(
                    paise = incomePaise,
                    stealth = stealth,
                    showPlus = incomePaise > 0L,
                    style = MaterialTheme.typography.titleMedium,
                    color = extra.income,
                )
            }
        }
    }
}

/** Sticky day header: date label on the left, net spend on the right, optional In/Out line. */
@Composable
private fun LedgerDayHeader(
    label: String,
    daySpendPaise: Long,
    dayInPaise: Long = 0L,
    dayOutPaise: Long = 0L,
    stealth: Boolean,
) {
    val extra = LocalKharchaExtraColors.current
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                when {
                    daySpendPaise > 0L -> MoneyText(
                        paise = daySpendPaise,
                        stealth = stealth,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    dayInPaise > 0L -> MoneyText(
                        paise = dayInPaise,
                        stealth = stealth,
                        showPlus = true,
                        style = MaterialTheme.typography.titleSmall,
                        color = extra.income,
                    )
                    else -> Text(
                        text = "—",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (dayInPaise > 0L && dayOutPaise > 0L) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "In",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        MoneyText(
                            paise = dayInPaise,
                            stealth = stealth,
                            showPlus = true,
                            style = MaterialTheme.typography.labelSmall,
                            color = extra.income,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Out",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        MoneyText(
                            paise = dayOutPaise,
                            stealth = stealth,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * One ledger row. Selection reuses the row surface (no second row widget):
 * a checkbox leads the row, the surface tints, and the click toggles instead
 * of opening anything while selection mode is on.
 */
@Composable
private fun SwipeableLedgerRow(
    tx: StoredTransaction,
    stealth: Boolean,
    selected: Boolean,
    selectionMode: Boolean,
    deleting: Boolean,
    showDivider: Boolean,
    showDate: Boolean,
    inGroupedCard: Boolean = false,
    onSwipeDelete: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    if (selectionMode || deleting) {
        TransactionRow(
            tx = tx,
            stealth = stealth,
            selected = selected,
            selectionMode = selectionMode,
            showDivider = showDivider,
            showDate = showDate,
            inGroupedCard = inGroupedCard,
            onClick = onClick,
            onLongClick = onLongClick,
        )
        return
    }
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                onSwipeDelete()
                true
            } else {
                false
            }
        },
    )
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(
                    text = "Delete",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        },
        content = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (inGroupedCard) MaterialTheme.colorScheme.surface
                        else MaterialTheme.colorScheme.background,
                    ),
            ) {
                TransactionRow(
                    tx = tx,
                    stealth = stealth,
                    selected = selected,
                    selectionMode = false,
                    showDivider = showDivider,
                    showDate = showDate,
                    inGroupedCard = inGroupedCard,
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
            }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TransactionRow(
    tx: StoredTransaction,
    footerText: String? = null,
    stealth: Boolean = false,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    showDivider: Boolean = true,
    showDate: Boolean = true,
    inGroupedCard: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val extra = LocalKharchaExtraColors.current
    val signedPaise = if (tx.isIncome) tx.amountPaise else -tx.amountPaise
    val date = formatDate(tx.timestampMs)
    val cornerBadge = MerchantDisplay.resolveCornerBadgeKind(
        CornerBadgeInput(needsReview = tx.needsReview, paymentMethod = tx.paymentMethod),
    ).takeUnless { tx.isIncome && it != CornerBadgeKind.REVIEW }
    val interaction = if (onClick != null || onLongClick != null) {
        Modifier.combinedClickable(
            onClick = { onClick?.invoke() },
            onLongClick = onLongClick,
        )
    } else {
        Modifier
    }
    val compactRow = LocalConfiguration.current.screenWidthDp < 360 ||
        LocalDensity.current.fontScale >= 1.5f
    val rowBg = when {
        selected -> MaterialTheme.colorScheme.surfaceVariant
        inGroupedCard -> Color.Transparent
        else -> MaterialTheme.colorScheme.surface
    }
    val hPad = if (inGroupedCard) 14.dp else 4.dp
    val vPad = if (inGroupedCard) 12.dp else 8.dp
    Surface(
        color = rowBg,
        modifier = Modifier
            .fillMaxWidth()
            .sizeIn(minHeight = 48.dp)
            .semantics(mergeDescendants = true) {}
            .then(interaction),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(horizontal = hPad, vertical = vPad)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (selectionMode) {
                        Checkbox(
                            checked = selected,
                            onCheckedChange = { onClick?.invoke() },
                        )
                    }
                    if (!compactRow) {
                        MerchantAvatarWithBadge(name = tx.merchant, badge = cornerBadge)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        // Single-line truncation prevents long raw UPI/merchant strings from blowing up row height.
                        Text(
                            text = tx.merchant,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // The sticky day header already carries the date; a row
                        // under it only repeats it. Header-less groups keep it.
                        val secondary = listOfNotNull(
                            tx.category.takeIf { it.isNotBlank() },
                            date.takeIf { showDate },
                        ).joinToString(" · ")
                        if (secondary.isNotEmpty()) {
                            Text(
                                text = secondary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (compactRow) {
                            MoneyText(
                                paise = signedPaise,
                                stealth = stealth,
                                isIncome = tx.isIncome,
                                // tnum: tabular figures on all money (Emil rule 6).
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    if (!compactRow) {
                        MoneyText(
                            paise = signedPaise,
                            stealth = stealth,
                            isIncome = tx.isIncome,
                            // tnum: tabular figures on all money (Emil rule 6).
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
                if (!footerText.isNullOrBlank()) {
                    Text(
                        text = footerText,
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.warn,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
            if (showDivider) {
                HorizontalDivider(
                    color = extra.hairline,
                    modifier = if (inGroupedCard) {
                        Modifier.padding(horizontal = hPad)
                    } else {
                        Modifier
                    },
                )
            }
        }
    }
}

/**
 * Shares the CSV as EXTRA_TEXT (no FileProvider in this app, so no file URI).
 * Returns false when no activity could be started.
 */
private fun shareLedgerCsv(context: Context, csv: String, rowCount: Int): Boolean {
    return try {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_SUBJECT, "kharcha-export.csv")
            putExtra(Intent.EXTRA_TEXT, csv)
        }
        val chooser = Intent.createChooser(
            send,
            "Export $rowCount transaction${if (rowCount == 1) "" else "s"}",
        )
        if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
