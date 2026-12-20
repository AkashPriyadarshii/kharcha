package io.kharcha.nativeapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.Money
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class QuickAddUiState(
    val amountText: String = "",
    val merchant: String = "",
    val category: String = CategoryRegistry.BUILTIN_CATEGORIES.first().name,
    val isIncome: Boolean = false,
    val isSaving: Boolean = false,
    val error: String? = null,
    val saved: Boolean = false,
) {
    /** Amount in paise; null while the field is still an unevaluated expression. */
    val amountPaise: Long? get() = Money.parseRupeesToPaise(amountText)

    val canSave: Boolean get() = !isSaving && (amountPaise ?: 0L) > 0L
}

/**
 * Owns the quick-add sheet state and the single insert through the
 * KharchaRepository seam. Save is honest: disabled until the amount parses
 * to a positive paise value, and a failed insert keeps the sheet open with
 * the error shown.
 */
class QuickAddViewModel(
    private val repository: KharchaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _uiState = MutableStateFlow(QuickAddUiState())
    val uiState: StateFlow<QuickAddUiState> = _uiState.asStateFlow()

    fun onAmountTextChange(text: String) {
        _uiState.update { it.copy(amountText = text, error = null) }
    }

    fun onKey(key: String) {
        _uiState.update { state ->
            when (key) {
                "⌫" -> state.copy(amountText = state.amountText.dropLast(1), error = null)
                "=" -> when (val result = QuickAddExpression.evaluate(state.amountText)) {
                    is QuickAddExpression.Result.Success ->
                        state.copy(amountText = QuickAddExpression.rupeesText(result.paise), error = null)
                    is QuickAddExpression.Result.Failure ->
                        state.copy(error = result.message)
                }
                else -> if (state.amountText.length >= 40) state
                else state.copy(amountText = state.amountText + key, error = null)
            }
        }
    }

    fun onMerchantChange(merchant: String) {
        _uiState.update { it.copy(merchant = merchant) }
    }

    fun onCategoryChange(category: String) {
        _uiState.update { it.copy(category = category) }
    }

    fun onKindChange(isIncome: Boolean) {
        _uiState.update { it.copy(isIncome = isIncome) }
    }

    fun consumeSaved() {
        _uiState.update { it.copy(saved = false) }
    }

    fun save() {
        val state = _uiState.value
        val amountPaise = state.amountPaise ?: return
        if (state.isSaving || amountPaise <= 0L) return
        _uiState.update { it.copy(isSaving = true, error = null) }
        viewModelScope.launch {
            try {
                val row = StoredTransaction(
                    id = 0L,
                    amountPaise = amountPaise,
                    merchant = state.merchant.trim().ifEmpty { "Manual entry" },
                    category = state.category,
                    isIncome = state.isIncome,
                    upiRef = null,
                    balancePaise = null,
                    accountMask = null,
                    bankName = null,
                    needsReview = false,
                    paymentMethod = "CASH",
                    note = null,
                    sender = "MANUAL",
                    timestampMs = nowMs(),
                    contentHash = "0", // Manual rows are exempt from the unique hash index.
                    isDeleted = false,
                )
                val ids = withContext(ioDispatcher) { repository.insertTransactions(listOf(row)) }
                if (ids.isNotEmpty() && ids.first() > 0L) {
                    _uiState.update { it.copy(isSaving = false, saved = true) }
                } else {
                    _uiState.update { it.copy(isSaving = false, error = "Couldn't save transaction. Nothing was saved.") }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isSaving = false, error = "Couldn't save transaction. ${e.message ?: "Try again."}")
                }
            }
        }
    }
}

fun quickAddViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { QuickAddViewModel(repository) }
