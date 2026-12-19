package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.data.CorrectionEventCounters
import io.kharcha.data.SettingsStore
import io.kharcha.data.correctionFixRate
import io.kharcha.engine.InboxItem
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ReviewItem(
    val tx: StoredTransaction,
    val reasonLabel: String,
)

data class ReviewUiState(
    val isLoading: Boolean = true,
    val items: List<ReviewItem> = emptyList(),
    val unrecognized: List<InboxItem> = emptyList(),
    /** False until seam-v2 lands: approve/fix/dismiss stay honestly disabled. */
    val actionsAvailable: Boolean = false,
    val busyId: Long? = null,
    val actionError: String? = null,
    val counters: CorrectionEventCounters? = null,
    val error: String? = null,
)

/** Plain-words labels for the parser's machine review-reason codes (JS review-inbox parity; raw codes/scores never shown). */
internal fun plainReviewReason(tx: StoredTransaction): String {
    return when (tx.reviewReason) {
        "uncorroborated" -> "Couldn’t confirm the amount"
        "fallback_merchant" -> "Merchant name was unclear"
        "contextual_amount" -> "Amount needed a second look"
        // Unknown codes get NO label (JS review-inbox omits them) — never invent copy.
        else -> ""
    }
}

class ReviewViewModel(
    private val repository: KharchaRepository,
    private val settingsStore: SettingsStore?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    // Seam-v2 bridge (RepositoryActions.kt): null on pre-merge release builds.
    // Seam v2 merged: repository now carries these methods directly (bridge deleted).
    private val actions: KharchaRepository = repository

    private val _uiState = MutableStateFlow(ReviewUiState(actionsAvailable = actions != null))
    val uiState: StateFlow<ReviewUiState> = _uiState.asStateFlow()

    init {
        refresh()
        if (settingsStore != null) {
            viewModelScope.launch {
                settingsStore.correctionEventCounters.collect { counters ->
                    _uiState.update { it.copy(counters = counters) }
                }
            }
        }
    }

    private var loadJob: kotlinx.coroutines.Job? = null

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val (items, unrecognized) = withContext(ioDispatcher) {
                    val reviewItems = repository.liveTransactions()
                        .filter { !it.isDeleted && it.needsReview }
                        .map { ReviewItem(tx = it, reasonLabel = plainReviewReason(it)) }
                    val inbox = actions?.unrecognizedInbox(UnrecognizedLimit) ?: emptyList()
                    reviewItems to inbox
                }
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    items = items,
                    unrecognized = unrecognized,
                    busyId = null,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = "Couldn't load transactions that need review.",
                )
            }
        }
    }

    /** Approve as-is: unchanged fields through seam-v2 updateTransaction (clears needs-review in engine). */
    fun approve(tx: StoredTransaction) {
        val seam = actions ?: return unavailable()
        runAction(tx.id) {
            seam.updateTransaction(tx.id, tx.merchant, tx.category, tx.note, tx.isIncome)
        }
    }

    /** Fix fields: inline editor values through seam-v2 updateTransaction. */
    fun fix(tx: StoredTransaction, merchant: String, category: String, note: String?) {
        val seam = actions ?: return unavailable()
        val cleanMerchant = merchant.trim()
        if (cleanMerchant.isEmpty()) {
            _uiState.update { it.copy(actionError = "Merchant can't be empty.") }
            return
        }
        runAction(tx.id) {
            seam.updateTransaction(
                tx.id,
                cleanMerchant,
                category.trim(),
                note?.trim()?.ifEmpty { null },
                tx.isIncome,
            )
        }
    }

    /** Not a transaction: existing softDelete seam — works even before seam-v2. */
    fun notATransaction(tx: StoredTransaction) {
        runAction(tx.id) {
            repository.softDelete(tx.id)
            true
        }
    }

    fun dismissUnrecognized(item: InboxItem) {
        val seam = actions ?: return unavailable()
        runAction(item.id) {
            seam.setInboxOutcome(item.id, "dismissed", null)
            true
        }
    }

    private fun unavailable() {
        _uiState.update {
            it.copy(actionError = "This action isn't available in this build yet.")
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
                    it.copy(actionError = "Couldn't save that change. The item may have changed — pull Refresh to check.")
                }
            }
            refresh()
        }
    }

    private companion object {
        const val UnrecognizedLimit = 20
    }
}

fun reviewViewModelFactory(
    repository: KharchaRepository,
    settingsStore: SettingsStore?,
): ViewModelProvider.Factory =
    kharchaViewModelFactory { ReviewViewModel(repository, settingsStore) }

@Composable
fun ReviewRoute(
    repository: KharchaRepository,
    settingsStore: SettingsStore?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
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
    onDismissUnrecognized: (InboxItem) -> Unit = {},
) {
    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 16.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
            Text(text = "Back")
        }
        TextButton(onClick = onRefresh, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
            Text(text = "Refresh")
        }
        Text(text = "Review inbox", style = MaterialTheme.typography.headlineMedium)
        Text(
            text = "Transactions flagged for a look — newest flagged first as stored.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        uiState.counters?.let { counters ->
            // JS parity: zero parts hidden; fix-rate shown only at >=5 reviewed events.
            // Counters move only via the seam side-effect on save — never written here.
            val parts = listOf(
                "approved as-is ${counters.approveAsIs}".takeIf { counters.approveAsIs > 0 },
                "fixed fields ${counters.fixFields}".takeIf { counters.fixFields > 0 },
                "edited, never reviewed ${counters.editNeverReviewed}".takeIf { counters.editNeverReviewed > 0 },
            ).filterNotNull()
            if (parts.isNotEmpty()) {
                val fixRate = correctionFixRate(counters)
                val rateText = if (fixRate.rate != null && fixRate.reviewedEvents >= 5) {
                    " · ${kotlin.math.floor(fixRate.rate!! * 100 + 0.5).toInt()}% needed a fix"
                } else ""
                Text(
                    text = "Reviewed so far: ${parts.joinToString(" · ")}$rateText.",
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
            }
        }
        uiState.actionError?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 12.dp).sizeIn(minHeight = 48.dp),
            )
        }
        when {
            uiState.error != null -> ExpressiveEmptyState(
                title = "Couldn't load the review inbox",
                message = uiState.error,
                modifier = Modifier.fillMaxWidth(),
            )
            uiState.isLoading && uiState.items.isEmpty() && uiState.unrecognized.isEmpty() -> ExpressiveEmptyState(
                title = "Loading…",
                message = "Transactions that need review will appear here.",
                modifier = Modifier.fillMaxWidth(),
            )
            uiState.items.isEmpty() && uiState.unrecognized.isEmpty() -> ExpressiveEmptyState(
                title = "Nothing needs review",
                message = "Flagged transactions will appear here.",
                modifier = Modifier.fillMaxWidth(),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().weight(1f),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(uiState.items, key = { "review-${it.tx.id}" }) { item ->
                    ReviewItemCard(
                        item = item,
                        actionsAvailable = uiState.actionsAvailable,
                        busy = uiState.busyId == item.tx.id,
                        anyBusy = uiState.busyId != null,
                        onApprove = { onApprove(item.tx) },
                        onFix = { merchant, category, note -> onFix(item.tx, merchant, category, note) },
                        onNotATransaction = { onNotATransaction(item.tx) },
                    )
                }
                if (uiState.unrecognized.isNotEmpty()) {
                    item(key = "unrecognized-header") {
                        Text(
                            text = "Not recognized",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                        )
                        Text(
                            text = "Messages Kharcha couldn't turn into a transaction.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    items(uiState.unrecognized, key = { "inbox-${it.id}" }) { inboxItem ->
                        UnrecognizedItemCard(
                            item = inboxItem,
                            actionsAvailable = uiState.actionsAvailable,
                            busy = uiState.busyId == inboxItem.id,
                            anyBusy = uiState.busyId != null,
                            onDismiss = { onDismissUnrecognized(inboxItem) },
                        )
                    }
                }
            }
        }
        if ((uiState.items.isNotEmpty() || uiState.unrecognized.isNotEmpty()) && !uiState.actionsAvailable) {
            Text(
                text = "Approving, fixing and dismissing aren't available in this build yet. " +
                    "\"Not a transaction\" still works.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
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
) {
    var editing by remember(item.tx.id) { mutableStateOf(false) }
    var merchant by remember(item.tx.id) { mutableStateOf(item.tx.merchant) }
    var category by remember(item.tx.id) { mutableStateOf(item.tx.category) }
    var note by remember(item.tx.id) { mutableStateOf(item.tx.note.orEmpty()) }
    val merchantDescription = item.tx.merchant

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .semantics { contentDescription = "Review $merchantDescription" },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TransactionRow(tx = item.tx, footerText = item.reasonLabel)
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
            Text(text = "Not a transaction")
        }
    }
}

@Composable
private fun UnrecognizedItemCard(
    item: InboxItem,
    actionsAvailable: Boolean,
    busy: Boolean,
    anyBusy: Boolean,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = item.sender, style = MaterialTheme.typography.titleMedium)
        Text(
            text = item.body,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = onDismiss,
            enabled = actionsAvailable && !anyBusy,
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        ) {
            Text(text = if (busy) "Working…" else "Dismiss")
        }
    }
}
