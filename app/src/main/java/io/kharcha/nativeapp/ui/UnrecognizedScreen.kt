package io.kharcha.nativeapp.ui

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.InboxItem
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaInitialTile
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaSkeleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Manual triage stamps this reason on the outcome write (never a parser reason). */
const val MANUAL_INBOX_REASON = "manual"

/**
 * Body preview for an inbox row. Normal mode is [inboxSnippet]; privacy mode
 * replaces the text with [REVIEW_STEALTH_MASK] so raw SMS amounts, account
 * fragments and UPI ids never render while the sender stays readable. A blank
 * body stays blank in both modes.
 */
fun unparsedBodyText(body: String, stealth: Boolean, maxChars: Int = 160): String {
    val snippet = inboxSnippet(body, maxChars)
    if (!stealth || snippet.isEmpty()) return snippet
    return REVIEW_STEALTH_MASK
}

data class UnrecognizedUiState(
    val isLoading: Boolean = true,
    val items: List<InboxItem> = emptyList(),
    val filter: InboxFilter = InboxFilter.WAITING,
    val busyId: Long? = null,
    val loadError: String? = null,
    val actionError: String? = null,
    val actionNotice: String? = null,
)

/**
 * Unrecognized inbox over the seam: [KharchaRepository.unrecognizedInbox]
 * lists rows, [KharchaRepository.setInboxOutcome] records the triage outcome
 * and [KharchaRepository.setInboxStatus] moves the row out of Waiting.
 */
class UnrecognizedViewModel(
    private val repository: KharchaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _uiState = MutableStateFlow(UnrecognizedUiState())
    val uiState: StateFlow<UnrecognizedUiState> = _uiState.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            repository.unrecognizedRevisions.drop(1).collect { refresh() }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            // Keep the list on screen during a post-action refresh; only the
            // first load (nothing to show yet) is a full loading state.
            _uiState.update { it.copy(isLoading = it.items.isEmpty(), loadError = null) }
            try {
                val rows = withContext(ioDispatcher) {
                    repository.unrecognizedInbox(UNRECOGNIZED_FETCH_LIMIT)
                }
                _uiState.update { it.copy(isLoading = false, items = rows, loadError = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, loadError = "Couldn't load your inbox.")
                }
            }
        }
    }

    fun selectFilter(filter: InboxFilter) {
        _uiState.update { it.copy(filter = filter, actionError = null, actionNotice = null) }
    }

    /** Record expense/income outcome, then mark the row taught so it leaves Waiting. */
    fun markOutcome(item: InboxItem, kind: String) {
        runAction(item.id, notice = "Saved as $kind.") {
            repository.setInboxOutcome(item.id, kind, MANUAL_INBOX_REASON)
            try {
                repository.setInboxStatus(item.id, "taught")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw PartialInboxUpdateException(
                    "Saved outcome as $kind, but couldn't move it out of Waiting. Please refresh and try again.",
                    e,
                )
            }
        }
    }

    fun dismiss(item: InboxItem) {
        runAction(item.id, notice = "Message dismissed.") {
            repository.setInboxStatus(item.id, "dismissed")
        }
    }

    fun reopen(item: InboxItem) {
        runAction(item.id, notice = "Moved back to Waiting.") {
            repository.setInboxStatus(item.id, "pending")
        }
    }

    private fun runAction(id: Long, notice: String, block: () -> Unit) {
        if (_uiState.value.busyId != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(busyId = id, actionError = null, actionNotice = null) }
            val error = try {
                withContext(ioDispatcher) { block() }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: PartialInboxUpdateException) {
                e.message ?: "Saved partially. Please refresh and try again."
            } catch (_: Exception) {
                "Couldn't save that change. Please try again."
            }
            _uiState.update {
                it.copy(
                    busyId = null,
                    actionError = error,
                    actionNotice = if (error == null) notice else null,
                )
            }
            // Re-read the seam either way: on failure the list must show the
            // stored truth, not an optimistic guess.
            refresh()
        }
    }
}

fun unrecognizedViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { UnrecognizedViewModel(repository) }

@Composable
fun UnrecognizedRoute(
    repository: KharchaRepository,
    onBack: () -> Unit,
    stealth: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val viewModel: UnrecognizedViewModel = viewModel(
        factory = unrecognizedViewModelFactory(repository),
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    UnrecognizedScreen(
        uiState = uiState,
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onSelectFilter = viewModel::selectFilter,
        onMarkOutcome = viewModel::markOutcome,
        onDismiss = viewModel::dismiss,
        onReopen = viewModel::reopen,
        stealth = stealth,
        modifier = modifier,
    )
}

@Composable
fun UnrecognizedScreen(
    uiState: UnrecognizedUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onRefresh: () -> Unit = {},
    onSelectFilter: (InboxFilter) -> Unit = {},
    onMarkOutcome: (InboxItem, String) -> Unit = { _, _ -> },
    onDismiss: (InboxItem) -> Unit = {},
    onReopen: (InboxItem) -> Unit = {},
    stealth: Boolean = false,
    // Injected for deterministic tests; production reads the real clock per snapshot.
    nowMs: Long = System.currentTimeMillis(),
) {
    val counts = inboxCounts(uiState.items)
    val visibleItems = filterInbox(uiState.items, uiState.filter)
    // Stable per list snapshot: relative labels don't need a live ticker.
    val now = remember(uiState.items, nowMs) { nowMs }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
            Text(text = "Back")
        }
        Text(text = "Unrecognized messages", style = MaterialTheme.typography.headlineMedium)
        Text(
            text = "${counts[InboxFilter.WAITING] ?: 0} waiting · keeps newest $UNRECOGNIZED_FETCH_LIMIT on this device",
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            text = "Taught and dismissed messages stay on this device until only the newest " +
                "$UNRECOGNIZED_FETCH_LIMIT remain, or you wipe your data.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            InboxFilter.entries.forEach { filter ->
                val isSelected = uiState.filter == filter
                KharchaPill(
                    text = "${filter.label} · ${counts[filter] ?: 0}",
                    selected = isSelected,
                    selectable = true,
                    onClick = { onSelectFilter(filter) },
                )
            }
        }
        uiState.actionError?.let { message ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                if (message.contains("refresh", ignoreCase = true)) {
                    TextButton(
                        onClick = onRefresh,
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = "Retry")
                    }
                }
            }
        }
        if (uiState.actionError == null && uiState.loadError == null) {
            uiState.actionNotice?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
        }
        if (uiState.loadError != null && uiState.items.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = uiState.loadError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onRefresh,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = "Retry")
                }
            }
        }
        when {
            uiState.isLoading && uiState.items.isEmpty() -> Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(3) { KharchaSkeleton(height = 96.dp) }
                Text(
                    text = "Loading…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Unrecognized messages will appear here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            uiState.loadError != null && uiState.items.isEmpty() -> KharchaEmptyState(
                title = "Couldn't load the inbox",
                subtitle = uiState.loadError.orEmpty(),
                actionLabel = "Retry",
                onAction = onRefresh,
                modifier = Modifier.fillMaxWidth(),
            )
            uiState.items.isEmpty() -> KharchaEmptyState(
                title = "Inbox zero",
                subtitle = "Messages the parser doesn't recognise will appear here instead of vanishing.",
                modifier = Modifier.fillMaxWidth(),
            )
            visibleItems.isEmpty() -> Text(
                text = "Nothing here yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 24.dp),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(visibleItems, key = { it.id }) { item ->
                    UnrecognizedItemCard(
                        item = item,
                        nowMs = now,
                        busy = uiState.busyId == item.id,
                        anyBusy = uiState.busyId != null,
                        onMarkOutcome = { kind -> onMarkOutcome(item, kind) },
                        onDismiss = { onDismiss(item) },
                        onReopen = { onReopen(item) },
                        stealth = stealth,
                    )
                }
            }
        }
    }
}

@Composable
private fun UnrecognizedItemCard(
    item: InboxItem,
    nowMs: Long,
    busy: Boolean,
    anyBusy: Boolean,
    onMarkOutcome: (String) -> Unit,
    onDismiss: () -> Unit,
    onReopen: () -> Unit,
    stealth: Boolean = false,
) {
    val actions = inboxActionAvailability(item.status, busy = anyBusy)
    val sender = senderLabel(item.sender)

    KharchaCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                KharchaInitialTile(text = sender)
                Text(
                    text = sender,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = buildString {
                    append(relativeTime(item.receivedMs, nowMs))
                    if (item.status != "pending") {
                        append(" · ")
                        append(statusLabel(item.status))
                        append(" · move back to Waiting to act on it")
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = unparsedBodyText(item.body, stealth),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (actions.canMarkOutcome) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onMarkOutcome("expense") },
                        enabled = !anyBusy,
                        modifier = Modifier
                            .weight(1f)
                            .sizeIn(minHeight = 48.dp)
                            .semantics { contentDescription = "Mark message from $sender as expense" },
                    ) {
                        Text(text = "Expense")
                    }
                    OutlinedButton(
                        onClick = { onMarkOutcome("income") },
                        enabled = !anyBusy,
                        modifier = Modifier
                            .weight(1f)
                            .sizeIn(minHeight = 48.dp)
                            .semantics { contentDescription = "Mark message from $sender as income" },
                    ) {
                        Text(text = "Income")
                    }
                }
            }
            if (actions.canDismiss) {
                TextButton(
                    onClick = onDismiss,
                    enabled = !anyBusy,
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = "Dismiss")
                }
            }
            if (actions.canReopen) {
                OutlinedButton(
                    onClick = onReopen,
                    enabled = !anyBusy,
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = "Move back to Waiting")
                }
            }
            if (busy) {
                Text(
                    text = "Working…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private class PartialInboxUpdateException(message: String, cause: Throwable) : Exception(message, cause)
