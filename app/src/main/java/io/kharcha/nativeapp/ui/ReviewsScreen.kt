package io.kharcha.nativeapp.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.StoredTransaction
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.PeriodKind
import io.kharcha.logic.PeriodReviewEntry
import io.kharcha.logic.PeriodReviewResult
import io.kharcha.logic.PeriodReviewTx
import io.kharcha.logic.PeriodReviews
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.icons.CategoryRingPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ReviewsUiState(
    val isLoading: Boolean = true,
    val period: PeriodKind = PeriodKind.MONTH,
    val offset: Int = 0,
    val review: PeriodReviewResult? = null,
    val error: String? = null,
)

/**
 * Period-reviews data over the seam: reads [KharchaRepository.liveTransactions]
 * once on [Dispatchers.IO] and rebuilds the ported [PeriodReviews] result when
 * the period tab or the offset changes. The anchor is fixed when the screen
 * opens, exactly like the JS `useState(() => Date.now())`.
 */
class ReviewsViewModel(
    private val repository: KharchaRepository,
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val anchorMs: Long = nowMsProvider()
    private val _uiState = MutableStateFlow(ReviewsUiState())
    val uiState: StateFlow<ReviewsUiState> = _uiState.asStateFlow()

    private var transactions: List<PeriodReviewTx> = emptyList()
    private var loadJob: Job? = null

    init {
        load()
    }

    fun refresh() {
        load()
    }

    fun selectPeriod(period: PeriodKind) {
        _uiState.update { it.copy(period = period) }
        // While a load is in flight the load's own rebuild reads the new period.
        if (!_uiState.value.isLoading) rebuild()
    }

    /** JS previous arrow: offset - 1, unbounded into the past. */
    fun previousPeriod() = shift(-1)

    /** JS next arrow: offset + 1 clamped at 0 (the current period). */
    fun nextPeriod() = shift(+1)

    private fun shift(delta: Int) {
        _uiState.update { state ->
            val next = if (delta > 0) minOf(0, state.offset + delta) else state.offset + delta
            state.copy(offset = next)
        }
        if (!_uiState.value.isLoading) rebuild()
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                transactions = withContext(ioDispatcher) {
                    repository.liveTransactions().map { it.toPeriodReviewTx() }
                }
                rebuild()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, error = "Couldn't load your transactions.")
                }
            }
        }
    }

    private fun rebuild() {
        val state = _uiState.value
        val anchor = reviewShiftedAnchor(state.period, anchorMs, state.offset)
        val review = PeriodReviews.computePeriodReview(transactions, state.period, anchor)
        _uiState.update { it.copy(isLoading = false, review = review, error = null) }
    }
}

fun reviewsViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { ReviewsViewModel(repository) }

private fun StoredTransaction.toPeriodReviewTx(): PeriodReviewTx = PeriodReviewTx(
    amountPaise = amountPaise,
    isIncome = isIncome,
    category = category,
    timestampMs = timestampMs,
    isDeleted = isDeleted,
    paymentMethod = paymentMethod,
)

/**
 * Route wrapper for period reviews.
 *
 * Stealth is a parameter rather than a store read: there is no native stealth
 * setting wired yet, so it defaults to false. When true every money figure is
 * masked with the JS dots.
 */
@Composable
fun ReviewsRoute(
    repository: KharchaRepository,
    onBack: () -> Unit,
    stealth: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val viewModel: ReviewsViewModel = viewModel(factory = reviewsViewModelFactory(repository))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ReviewsScreen(
        uiState = uiState,
        onBack = onBack,
        stealth = stealth,
        onPeriodSelected = viewModel::selectPeriod,
        onPreviousPeriod = viewModel::previousPeriod,
        onNextPeriod = viewModel::nextPeriod,
        onRetry = viewModel::refresh,
        modifier = modifier,
    )
}

/**
 * Reviews screen: Week/Month/Year tabs, previous/next period navigation, the
 * spent summary with its comparison delta, and the biggest category changes.
 */
@Composable
fun ReviewsScreen(
    uiState: ReviewsUiState,
    onBack: () -> Unit,
    stealth: Boolean = false,
    onPeriodSelected: (PeriodKind) -> Unit = {},
    onPreviousPeriod: () -> Unit = {},
    onNextPeriod: () -> Unit = {},
    onRetry: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text(text = "Back")
            }
            Text(text = "Reviews", style = MaterialTheme.typography.headlineMedium)
        }

        ReviewPeriodTabs(selected = uiState.period, onSelect = onPeriodSelected)

        val review = uiState.review
        when {
            review != null -> {
                ReviewNavRow(
                    label = reviewPeriodLabel(uiState.period, review.startMs, review.endMs),
                    canGoNext = uiState.offset < 0,
                    onPrevious = onPreviousPeriod,
                    onNext = onNextPeriod,
                )
                ReviewSummaryCard(review = review, period = uiState.period, stealth = stealth)
                ReviewChangesCard(entries = review.entries, stealth = stealth)
                Text(
                    text = "Based only on transactions recorded in this app. Figures may miss cash or untracked spending.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
                uiState.error?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Button(
                        onClick = onRetry,
                        modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                    ) {
                        Text(text = "Retry")
                    }
                }
            }
            uiState.isLoading -> ExpressiveEmptyState(
                title = "Loading…",
                message = "Your period review will appear here.",
                modifier = Modifier.fillMaxWidth(),
            )
            uiState.error != null -> Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExpressiveEmptyState(
                    title = "Couldn't load reviews",
                    message = uiState.error,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                ) {
                    Text(text = "Retry")
                }
            }
            else -> ExpressiveEmptyState(
                title = "No review yet",
                message = "Record a transaction to see a period review.",
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private val REVIEW_PERIODS = listOf(PeriodKind.WEEK, PeriodKind.MONTH, PeriodKind.YEAR)

private fun PeriodKind.tabLabel(): String = when (this) {
    PeriodKind.WEEK -> "Week"
    PeriodKind.MONTH -> "Month"
    PeriodKind.YEAR -> "Year"
}

@Composable
private fun ReviewPeriodTabs(selected: PeriodKind, onSelect: (PeriodKind) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = MaterialTheme.shapes.extraLarge,
            )
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        REVIEW_PERIODS.forEach { period ->
            val active = period == selected
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = if (active) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
                border = if (active) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
                modifier = Modifier
                    .weight(1f)
                    .sizeIn(minHeight = 48.dp)
                    .selectable(
                        selected = active,
                        role = Role.Tab,
                        onClick = { onSelect(period) },
                    ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = period.tabLabel(),
                        style = MaterialTheme.typography.titleSmall,
                        color = if (active) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewNavRow(
    label: String,
    canGoNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = onPrevious,
            contentPadding = PaddingValues(horizontal = 12.dp),
            modifier = Modifier
                .sizeIn(minHeight = 48.dp, minWidth = 48.dp)
                .semantics { contentDescription = "Previous period" },
        ) {
            Text(text = "‹", style = MaterialTheme.typography.titleLarge)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(
            onClick = onNext,
            enabled = canGoNext,
            contentPadding = PaddingValues(horizontal = 12.dp),
            modifier = Modifier
                .sizeIn(minHeight = 48.dp, minWidth = 48.dp)
                .semantics { contentDescription = "Next period" },
        ) {
            Text(text = "›", style = MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
private fun ReviewSummaryCard(
    review: PeriodReviewResult,
    period: PeriodKind,
    stealth: Boolean,
) {
    val extra = LocalKharchaExtraColors.current
    val deltaText = reviewDeltaText(review.spentDeltaPct, period, review.startMs, review.prevStartMs)
    val deltaColor = when (reviewDeltaTone(review.spentDeltaPct)) {
        ReviewDeltaTone.OVER -> extra.spendOver
        else -> MaterialTheme.colorScheme.primary
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extra.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Spent",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = reviewAmountLabel(review.spentPaise, stealth),
                style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                modifier = Modifier
                    .padding(top = 4.dp)
                    .semantics { contentDescription = reviewSpentAccessibilityLabel(review.spentPaise, stealth) },
            )
            Text(
                text = deltaText,
                style = MaterialTheme.typography.titleSmall,
                color = deltaColor,
                modifier = Modifier.padding(top = 6.dp),
            )
            HorizontalDivider(color = extra.hairline, modifier = Modifier.padding(top = 16.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Income recorded",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = reviewAmountLabel(review.incomePaise, stealth),
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        color = extra.income,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Transactions",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = review.count.toString(),
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReviewChangesCard(entries: List<PeriodReviewEntry>, stealth: Boolean) {
    val extra = LocalKharchaExtraColors.current
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extra.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "What changed most",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            if (entries.isEmpty()) {
                ExpressiveEmptyState(
                    title = "No spending changes",
                    message = "Nothing shifted in this period. Try another period.",
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                reviewEntryRows(entries, stealth).forEach { row ->
                    ReviewEntryRowView(row)
                }
            }
        }
    }
}

@Composable
private fun ReviewEntryRowView(row: ReviewEntryRow) {
    val extra = LocalKharchaExtraColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .sizeIn(minHeight = 52.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(ringColor(row.tileColorIndex), MaterialTheme.shapes.extraSmall),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = row.tileLetter,
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = row.category,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = row.spentLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = row.deltaLabel,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            color = when (row.tone) {
                ReviewDeltaTone.OVER -> extra.spendOver
                ReviewDeltaTone.ACCENT -> MaterialTheme.colorScheme.primary
                ReviewDeltaTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/** Solid tile from the shared ring palette, by row index like the JS screen. */
private fun ringColor(index: Int): Color {
    val hex = CategoryRingPalette[index % CategoryRingPalette.size].removePrefix("#")
    return Color(("FF$hex").toLong(16))
}
