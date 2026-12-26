package io.kharcha.nativeapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.kharcha.data.SettingsStore
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.FilterableTransaction
import io.kharcha.logic.PeriodSeries
import io.kharcha.logic.PeriodSeriesTx
import io.kharcha.logic.selectUnsortedQueue
import java.time.LocalDate
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.floor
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

    init {
        refresh()
        viewModelScope.launch {
            repository.transactionRevisions.drop(1).collect { refresh() }
        }
    }

    private var loadJob: kotlinx.coroutines.Job? = null

    // No Flow seam in KharchaRepository yet: each refresh re-reads the table
    // off the main thread (withContext below), so callers can refresh freely.
    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = it.transactions.isEmpty(), error = null) }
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

/** SettingsStore long key for the monthly budget limit, in paise. */
const val MONTHLY_LIMIT_KEY = "budget.monthlyLimitPaise"

/** JS store default (`useKharchaStore` initial state): ₹30,000 until a persisted value overrides it. */
const val DEFAULT_MONTHLY_LIMIT_PAISE: Long = 3_000_000L

data class PulseUiState(
    val isLoading: Boolean = true,
    val transactionCount: Int = 0,
    val needsReviewCount: Int = 0,
    val listenerBound: Boolean = false,
    /** 0 = not set on this device (no store wired); screen shows an honest unset state. */
    val monthlyLimitPaise: Long = 0L,
    /** null until the first repository snapshot succeeds (never flash ₹0 while loading/errored). */
    val monthSpendPaise: Long? = null,
    val remainingPaise: Long = 0L,
    /** Percent of the limit spent this month, 0..100 (JS pulseMetrics pct). */
    val spentPct: Int = 0,
    val daysLeft: Int = 0,
    /** Even-pace position in whole days (JS daysOver: negative = under pace). */
    val daysOver: Int = 0,
    /** Limit remainder spread over the days left, floored, never negative. */
    val dailySafePaise: Long = 0L,
    val inflowPaise: Long = 0L,
    val recentTransactions: List<StoredTransaction> = emptyList(),
    val unsortedCount: Int = 0,
    val unrecognizedCount: Int = 0,
    val rhythmCounts: Map<LocalDate, Int> = emptyMap(),
    val error: String? = null,
) {
    val hasLimit: Boolean get() = monthlyLimitPaise > 0L
    val hasSnapshot: Boolean get() = hasLimit && monthSpendPaise != null
}

/**
 * JS `computePulseBudgetMetrics` subset Pulse renders (pulseMetrics.ts):
 * remaining, spent pct (half-up like JS Math.round on positives), days left
 * inclusive of today, truncated even-pace days-over, floored daily-safe.
 */
internal fun pulseBudgetMetrics(spendPaise: Long, monthlyLimitPaise: Long, nowMs: Long): PulseUiState {
    val remaining = monthlyLimitPaise - spendPaise
    val pct = if (monthlyLimitPaise > 0L) {
        floor((spendPaise.toDouble() / monthlyLimitPaise.toDouble()) * 100.0 + 0.5).toInt().coerceIn(0, 100)
    } else {
        if (spendPaise > 0L) 100 else 0
    }
    val date = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), ZoneId.systemDefault())
    val daysInMonth = date.toLocalDate().lengthOfMonth()
    val daysLeft = (daysInMonth - date.dayOfMonth + 1).coerceAtLeast(1)
    val daysOver = if (monthlyLimitPaise > 0L) {
        // Double.toInt() truncates toward zero, matching JS Math.trunc here.
        ((spendPaise.toDouble() * daysInMonth.toDouble()) / monthlyLimitPaise.toDouble() - date.dayOfMonth).toInt()
    } else {
        0
    }
    val dailySafe = if (remaining > 0L) remaining / daysLeft else 0L
    return PulseUiState(
        monthlyLimitPaise = monthlyLimitPaise,
        monthSpendPaise = spendPaise,
        remainingPaise = remaining,
        spentPct = pct,
        daysLeft = daysLeft,
        daysOver = daysOver,
        dailySafePaise = dailySafe,
    )
}

class PulseViewModel(
    private val repository: KharchaRepository,
    private val settingsStore: SettingsStore?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {
    private val _uiState = MutableStateFlow(PulseUiState())
    val uiState: StateFlow<PulseUiState> = _uiState.asStateFlow()

    // Latest persisted limit; refresh() derives from it, the collector below
    // re-derives immediately when the user changes it elsewhere (Profile).
    @Volatile private var limitPaise: Long = 0L

    init {
        refresh()
        viewModelScope.launch {
            repository.transactionRevisions.drop(1).collect { refresh() }
        }
        if (settingsStore != null) {
            viewModelScope.launch {
                settingsStore.longFlow(MONTHLY_LIMIT_KEY, DEFAULT_MONTHLY_LIMIT_PAISE).collect { limit ->
                    limitPaise = if (limit > 0L) limit.coerceAtLeast(10_000L) else 0L
                    _uiState.update { current ->
                        val spend = current.monthSpendPaise ?: return@update current.copy(monthlyLimitPaise = limitPaise)
                        val derived = pulseBudgetMetrics(spend, limitPaise, nowMsProvider())
                        current.copy(
                            monthlyLimitPaise = derived.monthlyLimitPaise,
                            remainingPaise = derived.remainingPaise,
                            spentPct = derived.spentPct,
                            daysLeft = derived.daysLeft,
                            daysOver = derived.daysOver,
                            dailySafePaise = derived.dailySafePaise,
                        )
                    }
                }
            }
        }
    }

    private var loadJob: kotlinx.coroutines.Job? = null

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = it.monthSpendPaise == null, error = null) }
            try {
                val snapshot = withContext(ioDispatcher) {
                    val txs = repository.liveTransactions()
                    val nowMs = nowMsProvider()
                    // Current-month spend & inflow via ported PeriodSeries (its counted
                    // guards exclude Transfer / TRANSFER / deleted / future).
                    val currentMonth = PeriodSeries.buildMonthlySeries(
                        txs.map {
                            PeriodSeriesTx(
                                amountPaise = it.amountPaise,
                                isIncome = it.isIncome,
                                category = it.category,
                                paymentMethod = it.paymentMethod,
                                isDeleted = it.isDeleted,
                                timestampMs = it.timestampMs,
                            )
                        },
                        nowMs,
                        monthCount = 1,
                    ).lastOrNull()
                    val monthSpend = currentMonth?.spendPaise ?: 0L
                    val monthInflow = currentMonth?.incomePaise ?: 0L
                    val recentTransactions = txs
                        .filterNot { it.isDeleted }
                        .sortedByDescending { it.timestampMs }
                        .take(4)
                    val unsortedCount = selectUnsortedQueue(
                        txs.map {
                            FilterableTransaction(
                                id = it.id,
                                merchant = it.merchant,
                                category = it.category,
                                amountPaise = it.amountPaise,
                                isIncome = it.isIncome,
                                paymentMethod = it.paymentMethod,
                                needsReview = it.needsReview,
                                isDeleted = it.isDeleted,
                                timestampMs = it.timestampMs,
                                note = it.note,
                                upiRef = it.upiRef,
                            )
                        },
                    ).size
                    val unrecognizedCount = runCatching {
                        repository.unrecognizedInbox(50).size
                    }.getOrDefault(0)
                    val zone = ZoneId.systemDefault()
                    val todayDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
                    val startDate = todayDate.minusDays(29)
                    val rhythmCounts = txs
                        .filterNot { it.isDeleted }
                        .map { Instant.ofEpochMilli(it.timestampMs).atZone(zone).toLocalDate() }
                        .filter { !it.isBefore(startDate) && !it.isAfter(todayDate) }
                        .groupingBy { it }
                        .eachCount()
                    Snapshot(
                        repository.transactionCount(),
                        repository.needsReviewCount(),
                        repository.isNotificationListenerBound(),
                        monthSpend,
                        monthInflow,
                        recentTransactions,
                        unsortedCount,
                        unrecognizedCount,
                        rhythmCounts,
                        nowMs,
                    )
                }
                _uiState.update { current ->
                    val derived = pulseBudgetMetrics(snapshot.monthSpend, limitPaise, snapshot.nowMs)
                    current.copy(
                        isLoading = false,
                        transactionCount = snapshot.txCount,
                        needsReviewCount = snapshot.needsReviewCount,
                        listenerBound = snapshot.listenerBound,
                        monthlyLimitPaise = derived.monthlyLimitPaise,
                        monthSpendPaise = derived.monthSpendPaise,
                        remainingPaise = derived.remainingPaise,
                        spentPct = derived.spentPct,
                        daysLeft = derived.daysLeft,
                        daysOver = derived.daysOver,
                        dailySafePaise = derived.dailySafePaise,
                        inflowPaise = snapshot.monthInflow,
                        recentTransactions = snapshot.recentTransactions,
                        unsortedCount = snapshot.unsortedCount,
                        unrecognizedCount = snapshot.unrecognizedCount,
                        rhythmCounts = snapshot.rhythmCounts,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        error = "Couldn't load your summary.",
                    )
                }
            }
        }
    }

    private data class Snapshot(
        val txCount: Int,
        val needsReviewCount: Int,
        val listenerBound: Boolean,
        val monthSpend: Long,
        val monthInflow: Long,
        val recentTransactions: List<StoredTransaction>,
        val unsortedCount: Int,
        val unrecognizedCount: Int,
        val rhythmCounts: Map<LocalDate, Int>,
        val nowMs: Long,
    )
}

fun pulseViewModelFactory(
    repository: KharchaRepository,
    settingsStore: SettingsStore?,
): ViewModelProvider.Factory =
    kharchaViewModelFactory { PulseViewModel(repository, settingsStore) }
