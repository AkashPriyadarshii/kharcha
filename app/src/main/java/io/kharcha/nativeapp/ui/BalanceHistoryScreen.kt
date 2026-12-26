package io.kharcha.nativeapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.KharchaSkeleton
import io.kharcha.nativeapp.ui.design.KharchaStatTile
import io.kharcha.nativeapp.ui.design.MoneyText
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

data class BalanceHistoryUiState(
    val isLoading: Boolean = true,
    val txs: List<BalanceHistoryTx> = emptyList(),
    val range: BalanceRange = BalanceRange.DAYS_30,
    val error: String? = null,
)

/**
 * Reads the live ledger once over the seam and keeps the selected range. The
 * day anchor is fixed when the screen opens so the window cannot slide under
 * the user mid-session (same idea as Insights' `anchorMs`).
 */
class BalanceHistoryViewModel(
    private val repository: KharchaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMsProvider: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    /** Frozen at each load so the window cannot slide mid-session. */
    var anchorMs: Long = nowMsProvider()
        private set

    private val _uiState = MutableStateFlow(BalanceHistoryUiState())
    val uiState: StateFlow<BalanceHistoryUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.transactionRevisions.drop(1).collect { refresh() }
        }
    }

    fun refresh() {
        anchorMs = nowMsProvider()
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val txs = withContext(ioDispatcher) {
                    repository.liveTransactions().map { it.toBalanceHistoryTx() }
                }
                _uiState.update { it.copy(isLoading = false, txs = txs) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, error = "Couldn't load balance history.")
                }
            }
        }
    }

    fun selectRange(range: BalanceRange) {
        _uiState.update { it.copy(range = range) }
    }
}

fun balanceHistoryViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { BalanceHistoryViewModel(repository) }

@Composable
fun BalanceHistoryRoute(
    repository: KharchaRepository,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    val viewModel: BalanceHistoryViewModel =
        viewModel(factory = balanceHistoryViewModelFactory(repository))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.refresh() }
    val history = remember(uiState.txs, uiState.range) {
        balanceHistoryOf(uiState.txs, uiState.range.days, viewModel.anchorMs)
    }
    BalanceHistoryScreen(
        uiState = uiState,
        history = history,
        onSelectRange = viewModel::selectRange,
        onBack = onBack,
        modifier = modifier,
        stealth = stealth,
    )
}

@Composable
fun BalanceHistoryScreen(
    uiState: BalanceHistoryUiState,
    history: BalanceHistory,
    onSelectRange: (BalanceRange) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    val extra = LocalKharchaExtraColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text("Back")
            }
            Text(
                text = "Balance history",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
        }

        when {
            uiState.error != null -> KharchaEmptyState(
                title = "Couldn't load balance history",
                subtitle = errorSubtitle("Couldn't load balance history", uiState.error),
            )
            uiState.isLoading && uiState.txs.isEmpty() -> Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(2) { KharchaSkeleton(height = 110.dp) }
                Text(
                    text = "Loading balance history…",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            else -> {
                KharchaStatTile(
                    label = "Current total",
                    value = "",
                    footnote = "Net movement over the last ${history.rangeDays} days",
                    accent = if (history.totalPaise < 0L) extra.spendOver
                    else MaterialTheme.colorScheme.primary,
                    valueContent = {
                        MoneyText(
                            paise = history.totalPaise,
                            stealth = stealth,
                            showPlus = true,
                            style = MaterialTheme.typography.headlineMedium,
                            color = if (history.totalPaise < 0L) extra.spendOver
                            else MaterialTheme.colorScheme.primary,
                        )
                    },
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BalanceRange.entries.forEach { range ->
                        KharchaPill(
                            text = range.label,
                            selected = uiState.range == range,
                            selectable = true,
                            onClick = { onSelectRange(range) },
                        )
                    }
                }

                if (!history.hasTransactions) {
                    KharchaEmptyState(
                        title = "No transactions in this range",
                        subtitle = "Balance history appears once transactions land in the selected window.",
                    )
                } else {
                    BalanceChartCard(history = history, stealth = stealth)
                    MovementCallouts(history = history, stealth = stealth)
                }
            }
        }
    }
}

@Composable
private fun BalanceChartCard(history: BalanceHistory, stealth: Boolean) {
    val includeYear = history.rangeDays > 90
    KharchaCard {
        Text(
            text = "Running balance".uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        BalanceChart(
            buckets = history.buckets,
            rangeDays = history.rangeDays,
            includeYear = includeYear,
            stealth = stealth,
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp),
        )
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = history.buckets.firstOrNull()?.let {
                    balanceDayLabel(it.dayStartMs, includeYear)
                } ?: "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = history.buckets.lastOrNull()?.let {
                    balanceDayLabel(it.dayStartMs, includeYear)
                } ?: "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Line chart of the running balance, zero-baselined. A filled area under the
 * line and a dashed-free zero line keep it readable without axis labels; the
 * first/last dates live in text under the canvas so nothing can overlap.
 *
 * Dragging horizontally scrubs the nearest day: a marker follows the finger
 * and a callout (date + balance, stealth-aware) floats inside the chart
 * bounds. Releasing clears the selection. The scrubbed value is also the
 * chart's contentDescription so TalkBack reads what the marker points at.
 */
@Composable
private fun BalanceChart(
    buckets: List<BalanceDayBucket>,
    rangeDays: Int,
    includeYear: Boolean,
    stealth: Boolean,
    modifier: Modifier = Modifier,
) {
    val lineColor = MaterialTheme.colorScheme.primary
    val fillColor = lineColor.copy(alpha = 0.14f)
    val baselineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    val surfaceColor = MaterialTheme.colorScheme.surface
    var selectedIndex by remember(buckets) { mutableStateOf<Int?>(null) }
    val selectedLabel = selectedIndex?.let {
        scrubLabel(it, buckets, stealth = stealth, includeYear = includeYear)
    }
    val description = selectedLabel
        ?.let { "Running balance over the last $rangeDays days. $it" }
        ?: "Running balance over the last $rangeDays days"

    val minValue = remember(buckets) { minOf(0L, buckets.minOfOrNull { it.balancePaise } ?: 0L) }
    val maxValue = remember(buckets) { maxOf(0L, buckets.maxOfOrNull { it.balancePaise } ?: 0L) }
    val crossesZero = remember(buckets) {
        buckets.any { it.balancePaise < 0L } && buckets.any { it.balancePaise > 0L }
    }

    Box(modifier = modifier.semantics { contentDescription = description }) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(buckets) {
                    val plotWidth = size.width.toFloat()
                    fun selectAt(xPx: Float) {
                        selectedIndex = scrubIndex(xPx, 0f, plotWidth, buckets.size)
                            .takeIf { it >= 0 }
                    }
                    detectHorizontalDragGestures(
                        onDragStart = { offset -> selectAt(offset.x) },
                        onDragEnd = { selectedIndex = null },
                        onDragCancel = { selectedIndex = null },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            selectAt(change.position.x)
                        },
                    )
                },
        ) {
            if (buckets.isEmpty()) return@Canvas
            val strokeWidth = 2.dp.toPx()
            val span = (maxValue - minValue).coerceAtLeast(1L).toDouble()

            fun yOf(value: Long): Float =
                (size.height - ((value - minValue).toDouble() / span) * size.height)
                    .toFloat()
                    .coerceIn(0f, size.height)

            val baselineY = yOf(0L)
            drawLine(
                color = baselineColor,
                start = Offset(0f, baselineY),
                end = Offset(size.width, baselineY),
                strokeWidth = 1.dp.toPx(),
                pathEffect = if (crossesZero) {
                    PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()), 0f)
                } else {
                    null
                },
            )

            val count = buckets.size
            val stepX = if (count <= 1) 0f else size.width / (count - 1)
            val points = buckets.mapIndexed { index, bucket ->
                Offset(
                    x = if (count <= 1) size.width / 2f else index * stepX,
                    y = yOf(bucket.balancePaise),
                )
            }

            val area = Path().apply {
                moveTo(points.first().x, baselineY)
                points.forEach { lineTo(it.x, it.y) }
                lineTo(points.last().x, baselineY)
                close()
            }
            drawPath(area, fillColor)

            val line = Path().apply {
                moveTo(points.first().x, points.first().y)
                for (point in points.drop(1)) lineTo(point.x, point.y)
            }
            drawPath(
                path = line,
                color = lineColor,
                style = Stroke(
                    width = strokeWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )

            val point = selectedIndex?.let { points.getOrNull(it) }
            if (point != null) {
                drawLine(
                    color = lineColor.copy(alpha = 0.45f),
                    start = Offset(point.x, 0f),
                    end = Offset(point.x, size.height),
                    strokeWidth = 1.dp.toPx(),
                )
                drawCircle(color = lineColor, radius = 4.dp.toPx(), center = point)
                drawCircle(color = surfaceColor, radius = 2.dp.toPx(), center = point)
            }
        }

        if (buckets.isNotEmpty() && selectedLabel == null) {
            MoneyText(
                paise = maxValue,
                stealth = stealth,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.TopStart).padding(2.dp),
            )
            MoneyText(
                paise = minValue,
                stealth = stealth,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.BottomStart).padding(2.dp),
            )
        }

        if (selectedLabel != null) {
            // Flip to the nearer edge so the callout always sits inside the
            // chart bounds instead of clipping at the right/left edge.
            val nearStart = (selectedIndex ?: 0) * 2 < buckets.size
            KharchaPill(
                text = selectedLabel,
                modifier = Modifier
                    .align(if (nearStart) Alignment.TopStart else Alignment.TopEnd)
                    .padding(4.dp),
            )
        }
    }
}

@Composable
private fun MovementCallouts(history: BalanceHistory, stealth: Boolean) {
    val extra = LocalKharchaExtraColors.current
    KharchaSectionHeader(title = "Biggest movements")
    KharchaCard {
        val up = history.biggestUp
        val down = history.biggestDown
        if (up == null && down == null) {
            Text(
                text = "No up or down movement in this range.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            if (up != null) {
                MovementLine(
                    label = "Biggest gain",
                    bucket = up,
                    stealth = stealth,
                    color = extra.income,
                    showPlus = true,
                )
            }
            if (down != null) {
                MovementLine(
                    label = "Biggest drop",
                    bucket = down,
                    stealth = stealth,
                    color = extra.spendOver,
                    showPlus = false,
                )
            }
        }
    }
}

@Composable
private fun MovementLine(
    label: String,
    bucket: BalanceDayBucket,
    stealth: Boolean,
    color: Color,
    showPlus: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = balanceDayLabel(bucket.dayStartMs, includeYear = true),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        MoneyText(
            paise = bucket.netPaise,
            stealth = stealth,
            showPlus = showPlus,
            color = color,
        )
    }
}
