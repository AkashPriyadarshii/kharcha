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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.data.CorrectionEventCounters
import io.kharcha.data.SettingsStore
import io.kharcha.data.correctionFixRate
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
    val counters: CorrectionEventCounters? = null,
    val error: String? = null,
)

/** Plain-words labels for the parser's machine review-reason codes (JS review-inbox parity; raw codes/scores never shown). */
internal fun plainReviewReason(tx: StoredTransaction): String {
    val confidence = tx.confidence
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
    private val _uiState = MutableStateFlow(ReviewUiState())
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
                val items = withContext(ioDispatcher) {
                    repository.liveTransactions()
                        .filter { !it.isDeleted && it.needsReview }
                        .map { ReviewItem(tx = it, reasonLabel = plainReviewReason(it)) }
                }
                _uiState.value = _uiState.value.copy(isLoading = false, items = items)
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
    ReviewScreen(uiState = uiState, onBack = onBack, onRefresh = viewModel::refresh, modifier = modifier)
}

@Composable
fun ReviewScreen(uiState: ReviewUiState, onBack: () -> Unit, modifier: Modifier = Modifier, onRefresh: () -> Unit = {}) {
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
        when {
            uiState.error != null -> ExpressiveEmptyState(
                title = "Couldn't load the review inbox",
                message = uiState.error,
                modifier = Modifier.fillMaxWidth(),
            )
            uiState.isLoading -> ExpressiveEmptyState(
                title = "Loading…",
                message = "Transactions that need review will appear here.",
                modifier = Modifier.fillMaxWidth(),
            )
            uiState.items.isEmpty() -> ExpressiveEmptyState(
                title = "Nothing needs review",
                message = "Flagged transactions will appear here.",
                modifier = Modifier.fillMaxWidth(),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(uiState.items, key = { it.tx.id }) { item ->
                    TransactionRow(tx = item.tx, footerText = item.reasonLabel)
                }
            }
        }
        if (uiState.items.isNotEmpty()) {
            // Display-only by design this wave: no fake approve/fix actions.
            // TODO(wave-3): correction actions (approve-as-is / fix fields) wiring.
            Text(
                text = "Approving or fixing these isn't available yet in this build.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}
