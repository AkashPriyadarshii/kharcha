package io.kharcha.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.Money
import io.kharcha.logic.PeriodSeries
import io.kharcha.logic.PeriodSeriesEntry
import io.kharcha.logic.PeriodSeriesTx
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InsightsUiState(
    val isLoading: Boolean = true,
    val series: List<PeriodSeriesEntry> = emptyList(),
    val spendDeltaPct: Long? = null,
    val error: String? = null,
)

class InsightsViewModel(
    private val repository: KharchaRepository,
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _uiState = MutableStateFlow(InsightsUiState())
    val uiState: StateFlow<InsightsUiState> = _uiState.asStateFlow()

    init { refresh() }

    private var loadJob: kotlinx.coroutines.Job? = null

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                // API fit: map StoredTransaction -> PeriodSeriesTx (logic counting rules reused as-is).
                val series = withContext(ioDispatcher) {
                    val txs = repository.liveTransactions().map { tx ->
                        PeriodSeriesTx(
                            amountPaise = tx.amountPaise,
                            isIncome = tx.isIncome,
                            category = tx.category,
                            paymentMethod = tx.paymentMethod,
                            isDeleted = tx.isDeleted,
                            timestampMs = tx.timestampMs,
                        )
                    }
                    PeriodSeries.buildMonthlySeries(txs, nowMsProvider(), monthCount = 12)
                }
                val delta = if (series.size >= 2) {
                    PeriodSeries.seriesDeltaPct(series.last().spendPaise, series[series.size - 2].spendPaise)
                } else {
                    null
                }
                _uiState.value = InsightsUiState(isLoading = false, series = series, spendDeltaPct = delta)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.value = InsightsUiState(
                    isLoading = false,
                    series = _uiState.value.series,
                    error = "Couldn't load monthly history.",
                )
            }
        }
    }
}

fun insightsViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { InsightsViewModel(repository) }

@Composable
fun InsightsRoute(repository: KharchaRepository, modifier: Modifier = Modifier) {
    val viewModel: InsightsViewModel = viewModel(factory = insightsViewModelFactory(repository))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    InsightsScreen(uiState = uiState, onRefresh = viewModel::refresh, modifier = modifier)
}

@Composable
fun InsightsScreen(uiState: InsightsUiState, onRefresh: () -> Unit = {}, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Text(text = "Insights", style = MaterialTheme.typography.headlineMedium)
        TextButton(onClick = onRefresh, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
            Text(text = "Refresh")
        }
        Text(
            text = "Monthly spending",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        when {
            uiState.error != null -> ExpressiveEmptyState(
                title = "Couldn't load insights",
                message = uiState.error,
                modifier = Modifier.fillMaxWidth(),
            )
            uiState.isLoading -> MonthBarsLoadingReserve(modifier = Modifier.fillMaxWidth())
            uiState.series.isEmpty() -> ExpressiveEmptyState(
                title = "No monthly history yet",
                message = "Once counted transactions span a month, your monthly spending will appear here.",
                modifier = Modifier.fillMaxWidth(),
            )
            else -> {
                MonthBars(series = uiState.series, modifier = Modifier.fillMaxWidth())
                uiState.spendDeltaPct?.let { delta ->
                    Text(
                        text = buildString {
                            val latest = uiState.series.last()
                            val qualifier = if (!latest.complete) " (this month is still in progress)" else ""
                            when {
                                delta == 0L -> append("Latest month spending is about the same as the month before$qualifier.")
                                delta > 0 -> append("Latest month spending is up $delta% from the month before$qualifier.")
                                else -> append("Latest month spending is down ${-delta}% from the month before$qualifier.")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                if (uiState.series.size == 1) {
                    Text(
                        text = "Only one month of history so far.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                uiState.series.forEach { entry ->
                    MonthRow(entry = entry, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                }
            }
        }
    }
}

@Composable
private fun MonthBarsLoadingReserve(modifier: Modifier = Modifier) {
    // Same chart footprint as loaded bars: no layout shift when data lands.
    Box(
        modifier = modifier
            .height(168.dp)
            .sizeIn(minHeight = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Loading monthly spending…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MonthBars(series: List<PeriodSeriesEntry>, modifier: Modifier = Modifier) {
    val maxSpend = series.maxOf { it.spendPaise }.coerceAtLeast(1L)
    BoxWithConstraints(modifier = modifier.height(168.dp)) {
        val chartHeight = maxHeight
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            series.forEach { entry ->
                val fraction = entry.spendPaise.toFloat() / maxSpend.toFloat()
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    // Chart geometry only — labels below wrap freely, no fixed text heights.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (entry.spendPaise == 0L) 0.dp else (chartHeight * fraction).coerceAtLeast(4.dp))
                            .background(MaterialTheme.colorScheme.primary, shape = MaterialTheme.shapes.extraSmall),
                    )
                }
            }
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        series.forEach { entry ->
            Text(
                text = entry.label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MonthRow(entry: PeriodSeriesEntry, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = entry.label, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = buildString {
                        append("${entry.countedRows} counted")
                        if (!entry.complete) append(" · month in progress")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (entry.incomePaise > 0) {
                    Text(
                        text = "Income ${Money.formatPaise(entry.incomePaise)}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = Money.formatPaise(entry.spendPaise),
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            )
        }
    }
}
