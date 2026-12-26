package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.data.CorrectionEventCounters
import io.kharcha.data.SettingsStore
import io.kharcha.engine.InboxItem
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.AccountBalance
import io.kharcha.logic.BalanceDiscrepancies
import io.kharcha.logic.BalanceDiscrepancy
import io.kharcha.logic.BalanceGap
import io.kharcha.logic.BalanceGaps
import io.kharcha.logic.BalanceTxLike
import io.kharcha.logic.ReviewInbox
import io.kharcha.logic.ReviewInboxBalanceLike
import io.kharcha.logic.ReviewInboxItem
import io.kharcha.logic.ReviewInboxSource
import io.kharcha.logic.ReviewInboxSources
import io.kharcha.logic.ReviewInboxTxLike
import io.kharcha.logic.ReviewInboxUnrecognizedLike
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.KharchaSkeleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ReviewItem(
    val tx: StoredTransaction,
    val reasonLabel: String,
)

data class ReviewUiState(
    val isLoading: Boolean = true,
    /** Unified merge of balance mismatches, needs-review rows and pending messages. */
    val mergedItems: List<ReviewInboxItem> = emptyList(),
    /** Every derived balance gap; dismissed ones are filtered by [balanceGaps]. */
    val allGaps: List<BalanceGap> = emptyList(),
    val dismissals: Map<String, Long> = emptyMap(),
    val txById: Map<Long, StoredTransaction> = emptyMap(),
    val hasTransactions: Boolean = false,
    /** False until seam-v2 lands: approve/fix/dismiss stay honestly disabled. */
    val actionsAvailable: Boolean = false,
    val busyId: Long? = null,
    val actionError: String? = null,
    val counters: CorrectionEventCounters? = null,
    val stealth: Boolean = false,
    val error: String? = null,
) {
    val balanceGaps: List<BalanceGapCard> get() = balanceGapCards(allGaps, dismissals)
}

/** Plain-words labels for the parser's machine review-reason codes (raw codes/scores never shown). */
internal fun plainReviewReason(tx: StoredTransaction): String = reviewReasonLabel(tx.reviewReason)

private fun StoredTransaction.toBalanceTxLike(): BalanceTxLike = BalanceTxLike(
    id = id,
    amountPaise = amountPaise,
    isIncome = isIncome,
    category = category,
    timestampMs = timestampMs,
    isDeleted = isDeleted,
    bankName = bankName,
    accountMask = accountMask,
    balancePaise = balancePaise,
    paymentMethod = paymentMethod,
)

private fun StoredTransaction.toReviewInboxTxLike(): ReviewInboxTxLike = ReviewInboxTxLike(
    id = id,
    amountPaise = amountPaise,
    merchant = merchant,
    category = category,
    isIncome = isIncome,
    needsReview = needsReview,
    isDeleted = isDeleted,
    sender = sender,
    timestampMs = timestampMs,
    confidence = confidence,
    reviewReason = reviewReason,
)

private fun InboxItem.toReviewInboxUnrecognizedLike(): ReviewInboxUnrecognizedLike =
    ReviewInboxUnrecognizedLike(
        id = id,
        sender = sender,
        body = body,
        receivedMs = receivedMs,
        status = status,
    )

private fun BalanceDiscrepancy.toReviewInboxBalanceLike(): ReviewInboxBalanceLike =
    ReviewInboxBalanceLike(
        txId = txId,
        key = key,
        expectedPaise = expectedPaise,
        reportedPaise = reportedPaise,
        deltaPaise = deltaPaise,
        atMs = atMs,
    )

class ReviewViewModel(
    private val repository: KharchaRepository,
    private val settingsStore: SettingsStore?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ReviewUiState(actionsAvailable = true))
    val uiState: StateFlow<ReviewUiState> = _uiState.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            repository.transactionRevisions.drop(1).collect { refresh() }
        }
        viewModelScope.launch {
            repository.unrecognizedRevisions.drop(1).collect { refresh() }
        }
        if (settingsStore != null) {
            viewModelScope.launch {
                settingsStore.correctionEventCounters.collect { counters ->
                    _uiState.update { it.copy(counters = counters) }
                }
            }
            viewModelScope.launch {
                settingsStore.stringFlow(INSIGHT_DISMISSALS_SETTINGS_KEY).collect { raw ->
                    _uiState.update { it.copy(dismissals = decodeInsightDismissals(raw)) }
                }
            }
            viewModelScope.launch {
                // There is no native stealth setting screen yet; the generic
                // DataStore flag is honoured when present, defaulting to off.
                settingsStore.booleanFlow(STEALTH_SETTINGS_KEY, false).collect { stealth ->
                    _uiState.update { it.copy(stealth = stealth) }
                }
            }
        }
    }

    private var loadJob: Job? = null

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val loaded = withContext(ioDispatcher) {
                    val live = repository.liveTransactions()
                    val inbox = repository.unrecognizedInbox(UnrecognizedLimit)
                    val balanceTxs = live.map { it.toBalanceTxLike() }
                    val discrepancies = BalanceDiscrepancies.findBalanceDiscrepancies(balanceTxs)
                    // As-of the newest transaction (pure; no clock read in render).
                    val newestMs = live.maxOfOrNull { it.timestampMs } ?: 0L
                    val derivedBalances = AccountBalance.derivedBalancesByAccount(balanceTxs, newestMs)
                    LoadedInbox(
                        live = live,
                        merged = ReviewInbox.mergeReviewInbox(
                            ReviewInboxSources(
                                transactions = live.map { it.toReviewInboxTxLike() },
                                balanceDiscrepancies = discrepancies.map { it.toReviewInboxBalanceLike() },
                                unrecognized = inbox.map { it.toReviewInboxUnrecognizedLike() },
                            ),
                        ),
                        gaps = BalanceGaps.findBalanceGaps(discrepancies, derivedBalances),
                    )
                }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        mergedItems = loaded.merged,
                        allGaps = loaded.gaps,
                        txById = loaded.live.associateBy { tx -> tx.id },
                        hasTransactions = loaded.live.isNotEmpty(),
                        busyId = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A loader throw is an error state, never an empty inbox.
                _uiState.update {
                    it.copy(isLoading = false, error = "Couldn’t load your inbox.")
                }
            }
        }
    }

    /** Approve as-is: unchanged fields through seam-v2 updateTransaction (clears needs-review in engine). */
    fun approve(tx: StoredTransaction) {
        runAction(tx.id) {
            repository.updateTransaction(tx.id, tx.merchant, tx.category, tx.note, tx.isIncome)
        }
    }

    /** Fix fields: inline editor values through seam-v2 updateTransaction. */
    fun fix(tx: StoredTransaction, merchant: String, category: String, note: String?) {
        val cleanMerchant = merchant.trim()
        if (cleanMerchant.isEmpty()) {
            _uiState.update { it.copy(actionError = "Merchant can't be empty.") }
            return
        }
        runAction(tx.id) {
            repository.updateTransaction(
                tx.id,
                cleanMerchant,
                category.trim(),
                note?.trim()?.ifEmpty { null },
                tx.isIncome,
            )
        }
    }

    /** Not a transaction: existing softDelete seam. */
    fun notATransaction(tx: StoredTransaction) {
        runAction(tx.id) {
            repository.softDelete(tx.id)
            true
        }
    }

    fun dismissUnrecognized(id: Long) {
        runAction(id) {
            repository.setInboxStatus(id, "dismissed")
            true
        }
    }

    /**
     * Dismiss one balance-gap card: stamp now, re-sanitize and persist the
     * record under [INSIGHT_DISMISSALS_SETTINGS_KEY]. Gaps stay flag-only.
     */
    fun dismissBalanceGap(key: String) {
        val next = dismissInsight(_uiState.value.dismissals, key, System.currentTimeMillis())
        if (next == _uiState.value.dismissals) return
        _uiState.update { it.copy(dismissals = next) }
        val store = settingsStore ?: return
        viewModelScope.launch {
            store.setString(INSIGHT_DISMISSALS_SETTINGS_KEY, encodeInsightDismissals(next))
        }
    }

    private fun runAction(id: Long, block: () -> Boolean) {
        if (_uiState.value.busyId != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(busyId = id, actionError = null) }
            val ok = try {
                withContext(ioDispatcher) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            _uiState.update { it.copy(busyId = null) }
            if (!ok) {
                _uiState.update {
                    it.copy(actionError = "Couldn't save that change. The item may have changed — tap Refresh to check.")
                }
            }
            refresh()
        }
    }

    private data class LoadedInbox(
        val live: List<StoredTransaction>,
        val merged: List<ReviewInboxItem>,
        val gaps: List<BalanceGap>,
    )

    private companion object {
        const val UnrecognizedLimit = 200
    }
}

fun reviewViewModelFactory(
    repository: KharchaRepository,
    settingsStore: SettingsStore?,
): ViewModelProvider.Factory = kharchaViewModelFactory { ReviewViewModel(repository, settingsStore) }

@Composable
fun ReviewRoute(
    repository: KharchaRepository,
    settingsStore: SettingsStore?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    // Documented gap: navigation is owned by KharchaAppShell (not editable in
    // this slice), so these default to no-ops until the shell wires them.
    onOpenLedger: (reviewOnly: Boolean) -> Unit = {},
    onOpenUnrecognized: (id: Long?) -> Unit = {},
) {
    val viewModel: ReviewViewModel = viewModel(
        factory = reviewViewModelFactory(repository, settingsStore),
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ReviewScreen(
        uiState = uiState,
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onApprove = viewModel::approve,
        onFix = viewModel::fix,
        onNotATransaction = viewModel::notATransaction,
        onDismissUnrecognized = viewModel::dismissUnrecognized,
        onDismissBalanceGap = viewModel::dismissBalanceGap,
        onOpenLedger = onOpenLedger,
        onOpenUnrecognized = onOpenUnrecognized,
        modifier = modifier,
    )
}

@Composable
fun ReviewScreen(
    uiState: ReviewUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onRefresh: () -> Unit = {},
    onApprove: (StoredTransaction) -> Unit = {},
    onFix: (StoredTransaction, String, String, String?) -> Unit = { _, _, _, _ -> },
    onNotATransaction: (StoredTransaction) -> Unit = {},
    onDismissUnrecognized: (Long) -> Unit = {},
    onDismissBalanceGap: (String) -> Unit = {},
    onOpenLedger: (reviewOnly: Boolean) -> Unit = {},
    onOpenUnrecognized: (id: Long?) -> Unit = {},
    // Injected for deterministic tests; production reads the real clock per snapshot.
    nowMs: Long = System.currentTimeMillis(),
) {
    val counts = remember(uiState.mergedItems) { reviewSectionCounts(uiState.mergedItems) }
    val countLine = reviewCountLine(uiState.mergedItems.size, counts, uiState.counters)
    val now = remember(uiState.mergedItems, uiState.allGaps, uiState.dismissals, nowMs) { nowMs }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    imageVector = ReviewBackIcon,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = "Review inbox",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    imageVector = ReviewRefreshIcon,
                    contentDescription = "Refresh",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Text(
            text = countLine,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        uiState.actionError?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
        when {
            uiState.error != null -> KharchaEmptyState(
                title = "Couldn't load your inbox",
                subtitle = errorSubtitle("Couldn't load your inbox", uiState.error.orEmpty()),
                actionLabel = "Retry",
                onAction = onRefresh,
                modifier = Modifier.fillMaxWidth(),
            )
            uiState.isLoading && uiState.mergedItems.isEmpty() -> Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(3) { KharchaSkeleton(height = 96.dp) }
                Text(
                    text = "Loading inbox…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            uiState.mergedItems.isEmpty() -> KharchaEmptyState(
                title = if (uiState.hasTransactions) "Inbox zero" else "Nothing captured yet",
                subtitle = if (uiState.hasTransactions) {
                    "Balance mismatches, unsure transactions, and unrecognized messages will appear here."
                } else {
                    "Scan your SMS inbox to pull in transactions to review."
                },
                modifier = Modifier.fillMaxWidth(),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().weight(1f),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "evidence-note") {
                    Text(
                        text = "Saved entries show the details we worked out. Full message text is shown only for unrecognized messages.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                for (section in reviewSections(uiState.mergedItems)) {
                    item(key = "section-${section.source.wire}") {
                        KharchaSectionHeader(title = section.title, count = section.rows.size)
                    }
                    if (section.source == ReviewInboxSource.BALANCE) {
                        items(uiState.balanceGaps, key = { "gap-${it.dismissalKey}" }) { gap ->
                            BalanceGapCardView(
                                card = gap,
                                nowMs = now,
                                stealth = uiState.stealth,
                                onDismiss = { onDismissBalanceGap(gap.dismissalKey) },
                            )
                        }
                    }
                    items(section.visibleRows, key = { "item-${it.id}" }) { item ->
                        when (item.source) {
                            ReviewInboxSource.REVIEW -> {
                                val tx = item.txId?.let { uiState.txById[it] }
                                if (tx != null) {
                                    ReviewItemCard(
                                        item = ReviewItem(tx = tx, reasonLabel = plainReviewReason(tx)),
                                        actionsAvailable = uiState.actionsAvailable,
                                        busy = uiState.busyId == tx.id,
                                        anyBusy = uiState.busyId != null,
                                        onApprove = { onApprove(tx) },
                                        onFix = { merchant, category, note ->
                                            onFix(tx, merchant, category, note)
                                        },
                                        onNotATransaction = { onNotATransaction(tx) },
                                        stealth = uiState.stealth,
                                    )
                                } else {
                                    MergedInboxRow(
                                        item = item,
                                        reason = section.reason,
                                        nowMs = now,
                                        stealth = uiState.stealth,
                                        onOpen = { onOpenLedger(true) },
                                    )
                                }
                            }
                            ReviewInboxSource.BALANCE -> MergedInboxRow(
                                item = item,
                                reason = section.reason,
                                nowMs = now,
                                stealth = uiState.stealth,
                                onOpen = { onOpenLedger(false) },
                            )
                            ReviewInboxSource.UNPARSED -> UnparsedInboxRow(
                                item = item,
                                reason = section.reason,
                                nowMs = now,
                                stealth = uiState.stealth,
                                busy = uiState.busyId == item.refId.toLongOrNull(),
                                anyBusy = uiState.busyId != null,
                                onOpen = { onOpenUnrecognized(item.refId.toLongOrNull()) },
                                onDismiss = { item.refId.toLongOrNull()?.let(onDismissUnrecognized) },
                            )
                        }
                    }
                    if (section.capped) {
                        item(key = "footer-${section.source.wire}") {
                            Column {
                                Text(
                                    text = sectionFooterText(section).orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(
                                    onClick = {
                                        when (section.source) {
                                            ReviewInboxSource.UNPARSED -> onOpenUnrecognized(null)
                                            ReviewInboxSource.REVIEW -> onOpenLedger(true)
                                            ReviewInboxSource.BALANCE -> onOpenLedger(false)
                                        }
                                    },
                                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                                ) {
                                    Text(text = "See all ›")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BalanceGapCardView(
    card: BalanceGapCard,
    nowMs: Long,
    stealth: Boolean,
    onDismiss: () -> Unit,
) {
    KharchaCard {
        Text(text = balanceGapHeadline(card, stealth), style = MaterialTheme.typography.titleSmall)
        Text(
            text = balanceGapMeta(card, nowMs),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        TextButton(
            onClick = onDismiss,
            modifier = Modifier.sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Dismiss")
        }
    }
}

/** Read-only merged row for balance mismatches (and review rows whose tx is gone). */
@Composable
private fun MergedInboxRow(
    item: ReviewInboxItem,
    reason: String,
    nowMs: Long,
    stealth: Boolean,
    onOpen: () -> Unit,
) {
    val detail = remember(item, stealth) { reviewRowDetail(item, stealth) }
    KharchaCard(
        modifier = Modifier.semantics { contentDescription = reviewRowLabel(item, nowMs, stealth) },
        onClick = onOpen,
    ) {
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            text = "$reason · ${relativeTime(item.timestampMs, nowMs)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        if (detail != null) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun UnparsedInboxRow(
    item: ReviewInboxItem,
    reason: String,
    nowMs: Long,
    busy: Boolean,
    anyBusy: Boolean,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    stealth: Boolean = false,
) {
    KharchaCard(onClick = onOpen) {
        Text(text = item.title, style = MaterialTheme.typography.titleSmall)
        Text(
            text = "$reason · ${relativeTime(item.timestampMs, nowMs)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        item.body?.let { body ->
            Text(
                text = unparsedBodyText(body, stealth),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        OutlinedButton(
            onClick = onDismiss,
            enabled = !anyBusy,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp).padding(top = 8.dp),
        ) {
            Text(text = if (busy) "Working…" else "Dismiss")
        }
    }
}

@Composable
private fun ReviewItemCard(
    item: ReviewItem,
    actionsAvailable: Boolean,
    busy: Boolean,
    anyBusy: Boolean,
    onApprove: () -> Unit,
    onFix: (merchant: String, category: String, note: String?) -> Unit,
    onNotATransaction: () -> Unit,
    stealth: Boolean = false,
) {
    var editing by remember(item.tx.id) { mutableStateOf(false) }
    var merchant by remember(item.tx.id) { mutableStateOf(item.tx.merchant) }
    var category by remember(item.tx.id) { mutableStateOf(item.tx.category) }
    var note by remember(item.tx.id) { mutableStateOf(item.tx.note.orEmpty()) }
    val merchantDescription = item.tx.merchant

    KharchaCard(
        modifier = Modifier.semantics { contentDescription = "Review $merchantDescription" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TransactionRow(tx = item.tx, footerText = item.reasonLabel, stealth = stealth)
            if (!actionsAvailable) {
                Text(
                    text = "Approve and Fix aren't available in this build yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(
                onClick = onApprove,
                enabled = actionsAvailable && !anyBusy,
                modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
            ) {
                Text(text = if (busy) "Working…" else "Approve")
            }
            OutlinedButton(
                onClick = { editing = !editing },
                enabled = actionsAvailable && !anyBusy,
                modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
            ) {
                Text(text = if (editing) "Cancel fix" else "Fix")
            }
            if (editing) {
                OutlinedTextField(
                    value = merchant,
                    onValueChange = { merchant = it },
                    label = { Text(text = "Merchant") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp)
                        .semantics { contentDescription = "Merchant for $merchantDescription" },
                )
                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it },
                    label = { Text(text = "Category") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp)
                        .semantics { contentDescription = "Category for $merchantDescription" },
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(text = "Note (optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp)
                        .semantics { contentDescription = "Note for $merchantDescription" },
                )
                Button(
                    onClick = {
                        onFix(merchant, category, note.ifBlank { null })
                        editing = false
                    },
                    enabled = !anyBusy && merchant.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = if (busy) "Saving…" else "Save fix")
                }
            }
            TextButton(
                onClick = onNotATransaction,
                enabled = !anyBusy,
                modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
            ) {
                Text(
                    text = "Not a transaction",
                    color = if (!anyBusy) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    },
                )
            }
        }
    }
}

private val ReviewBackIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ReviewBackArrow",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(19f, 12f)
            horizontalLineTo(5f)
            moveTo(11f, 6f)
            lineTo(5f, 12f)
            lineTo(11f, 18f)
        }
    }.build()
}

internal val ReviewRefreshIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ReviewRefresh",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(19.07f, 12f)
            arcTo(7.07f, 7.07f, 0f, true, true, 17f, 7f)
            moveTo(17f, 3.2f)
            verticalLineTo(7f)
            horizontalLineTo(13.2f)
        }
    }.build()
}
