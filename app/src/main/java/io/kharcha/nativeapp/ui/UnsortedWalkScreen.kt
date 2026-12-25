package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.data.SettingsStore
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.FilterableTransaction
import io.kharcha.logic.MerchantDisplay
import io.kharcha.logic.MerchantLabelInput
import io.kharcha.logic.selectUnsortedQueue
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.MoneyText
import io.kharcha.nativeapp.ui.icons.CategoryBadge
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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

/**
 * Categorize walk (JS `UnsortedWalk`): one unsorted expense at a time, with
 * category chips, "Not an expense" and "Skip", then the next row.
 */
data class UnsortedWalkUiState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val queue: List<FilterableTransaction> = emptyList(),
    val doneIds: Set<Long> = emptySet(),
    val busy: Boolean = false,
    val actionError: String? = null,
) {
    val remaining: List<FilterableTransaction> get() = remainingUnsorted(queue, doneIds)
    val current: FilterableTransaction? get() = remaining.firstOrNull()
    val progress: String? get() = unsortedProgressLabel(current, queue, doneIds)
}

/**
 * Walk state over the seam: the queue is [selectUnsortedQueue] of the live
 * rows, a category save goes through
 * [KharchaRepository.updateTransactionPreservingReview] (a field edit is not
 * a review outcome), and "Not an expense" soft-deletes the row.
 */
class UnsortedWalkViewModel(
    private val repository: KharchaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _uiState = MutableStateFlow(UnsortedWalkUiState())
    val uiState: StateFlow<UnsortedWalkUiState> = _uiState.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            repository.transactionRevisions.drop(1).collect { refresh() }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadError = null) }
            try {
                val rows = withContext(ioDispatcher) { repository.liveTransactions() }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        queue = selectUnsortedQueue(rows.map { row -> row.toWalkFilterable() }),
                        loadError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, loadError = "Couldn't load unsorted expenses.")
                }
            }
        }
    }

    fun saveCategory(category: String) = runAction(
        failure = "Failed to save category",
        block = { tx ->
            repository.updateTransactionPreservingReview(
                id = tx.id,
                merchant = tx.merchant,
                category = category,
                note = tx.note,
                // JS updateTx is called without opts here, so isIncome stays as stored.
                isIncome = null,
            )
        },
    )

    fun notAnExpense() = runAction(
        failure = "Failed to remove transaction",
        block = { tx ->
            repository.softDelete(tx.id)
            true
        },
    )

    fun skip() {
        val current = _uiState.value.current ?: return
        if (_uiState.value.busy) return
        _uiState.update {
            it.copy(actionError = null, doneIds = markUnsortedDone(it.doneIds, current.id))
        }
    }

    private fun runAction(failure: String, block: suspend (FilterableTransaction) -> Boolean) {
        val current = _uiState.value.current ?: return
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, actionError = null) }
            try {
                val saved = withContext(ioDispatcher) { block(current) }
                if (!saved) {
                    _uiState.update { it.copy(busy = false, actionError = failure) }
                    return@launch
                }
                _uiState.update {
                    it.copy(busy = false, doneIds = markUnsortedDone(it.doneIds, current.id))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(busy = false, actionError = failure) }
            }
        }
    }
}

fun unsortedWalkViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { UnsortedWalkViewModel(repository) }

@Composable
fun UnsortedWalkRoute(
    repository: KharchaRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    settingsStore: SettingsStore? = null,
    stealth: Boolean = false,
) {
    val context = LocalContext.current
    val store = settingsStore ?: remember(context) { SettingsStore(context) }
    val categoryStore = remember(store) { CategoriesStore(store) }
    val registry by remember(categoryStore) { categoryStore.registryFlow() }
        .collectAsStateWithLifecycle(initialValue = CategoryRegistryState())
    val categoryEntries = remember(registry) {
        mergeCategoryRegistry(registry.custom, registry.hiddenIds)
    }
    val viewModel: UnsortedWalkViewModel = viewModel(
        factory = unsortedWalkViewModelFactory(repository),
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    UnsortedWalkScreen(
        uiState = uiState,
        categoryEntries = categoryEntries,
        onBack = onBack,
        onRetry = viewModel::refresh,
        onCategory = viewModel::saveCategory,
        onNotAnExpense = viewModel::notAnExpense,
        onSkip = viewModel::skip,
        modifier = modifier,
        stealth = stealth,
    )
}

@Composable
fun UnsortedWalkScreen(
    uiState: UnsortedWalkUiState,
    categoryEntries: List<CategoryEntry>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
    onRetry: () -> Unit = {},
    onCategory: (String) -> Unit = {},
    onNotAnExpense: () -> Unit = {},
    onSkip: () -> Unit = {},
) {
    val current = uiState.current
    val pickerCategories = unsortedPickerCategories(
        visibleNames = CategoryRegistry.visibleCategories(categoryEntries).map { it.name },
        currentCategory = current?.category,
    )
    val extra = LocalKharchaExtraColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        TextButton(
            onClick = onBack,
            enabled = !uiState.busy,
            modifier = Modifier.sizeIn(minHeight = 48.dp),
        ) {
            Text(text = "Back")
        }
        Text(text = "Unsorted expenses", style = MaterialTheme.typography.headlineMedium)
        uiState.progress?.let { progress ->
            Text(
                text = progress,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
        }

        when {
            uiState.isLoading && uiState.queue.isEmpty() -> Text(
                text = "Loading…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 24.dp),
            )
            uiState.loadError != null && uiState.queue.isEmpty() -> Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = uiState.loadError,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = onRetry, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                    Text(text = "Retry")
                }
            }
            current == null -> Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text = "All caught up", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "No expenses need a category.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier.sizeIn(minHeight = 48.dp).padding(top = 8.dp),
                ) {
                    Text(text = "Done")
                }
            }
            else -> {
                KharchaCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CategoryBadge(category = current.category)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = MerchantDisplay.resolveMerchantLabel(
                                    MerchantLabelInput(
                                        merchant = current.merchant,
                                        isIncome = current.isIncome,
                                        paymentMethod = current.paymentMethod,
                                    ),
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = listOfNotNull(
                                    walkDateLabel(current.timestampMs),
                                    current.category.takeIf { it.isNotBlank() },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        MoneyText(
                            paise = current.amountPaise,
                            stealth = stealth,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
                if (current.needsReview) {
                    Text(
                        text = "Needs review",
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.warn,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                Text(
                    text = "What was this?",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    pickerCategories.forEach { category ->
                        KharchaPill(
                            text = category,
                            enabled = !uiState.busy,
                            onClick = { onCategory(category) },
                            modifier = Modifier
                                .sizeIn(minHeight = 48.dp)
                                .semantics { contentDescription = "Categorize as $category" },
                        )
                    }
                }

                uiState.actionError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                if (uiState.busy) {
                    Text(
                        text = "Working…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onNotAnExpense,
                        enabled = !uiState.busy,
                        modifier = Modifier.weight(1f).sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = "Not an expense")
                    }
                    OutlinedButton(
                        onClick = onSkip,
                        enabled = !uiState.busy,
                        modifier = Modifier.weight(1f).sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = "Skip")
                    }
                }
            }
        }
    }
}

private const val WALK_DATE_PATTERN = "d MMM yyyy"

/** The walk only needs the fields carried by [FilterableTransaction]. */
private fun StoredTransaction.toWalkFilterable(): FilterableTransaction = FilterableTransaction(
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

private fun walkDateLabel(timestampMs: Long?): String? {
    if (timestampMs == null) return null
    return SimpleDateFormat(WALK_DATE_PATTERN, Locale.forLanguageTag("en-IN")).format(Date(timestampMs))
}
