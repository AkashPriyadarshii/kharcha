package io.kharcha.nativeapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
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

/** Shared factory helper: ViewModels are factory-injected with the repo (DEBUG fake / release real, decided in MainActivity). */
internal fun <T : ViewModel> kharchaViewModelFactory(create: () -> T): ViewModelProvider.Factory =
    object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <M : ViewModel> create(modelClass: Class<M>): M = create() as M
    }

data class LedgerUiState(
    val isLoading: Boolean = true,
    val transactions: List<StoredTransaction> = emptyList(),
    val error: String? = null,
)

class LedgerViewModel(
    private val repository: KharchaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _uiState = MutableStateFlow(LedgerUiState())
    val uiState: StateFlow<LedgerUiState> = _uiState.asStateFlow()

    init { refresh() }

    private var loadJob: kotlinx.coroutines.Job? = null

    // TODO(port): KharchaRepository has no Flow seam yet; load off-main per refresh.
    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val rows = withContext(ioDispatcher) { repository.liveTransactions() }
                _uiState.value = LedgerUiState(isLoading = false, transactions = rows)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.value = LedgerUiState(
                    isLoading = false,
                    transactions = _uiState.value.transactions,
                    error = "Couldn't load transactions.",
                )
            }
        }
    }
}

fun ledgerViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { LedgerViewModel(repository) }

data class PulseUiState(
    val isLoading: Boolean = true,
    val transactionCount: Int = 0,
    val needsReviewCount: Int = 0,
    val listenerBound: Boolean = false,
    val error: String? = null,
)

class PulseViewModel(
    private val repository: KharchaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _uiState = MutableStateFlow(PulseUiState())
    val uiState: StateFlow<PulseUiState> = _uiState.asStateFlow()

    init { refresh() }

    private var loadJob: kotlinx.coroutines.Job? = null

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val snapshot = withContext(ioDispatcher) {
                    Triple(
                        repository.transactionCount(),
                        repository.needsReviewCount(),
                        repository.isNotificationListenerBound(),
                    )
                }
                _uiState.value = PulseUiState(
                    isLoading = false,
                    transactionCount = snapshot.first,
                    needsReviewCount = snapshot.second,
                    listenerBound = snapshot.third,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = "Couldn't load your summary.",
                )
            }
        }
    }
}

fun pulseViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { PulseViewModel(repository) }
