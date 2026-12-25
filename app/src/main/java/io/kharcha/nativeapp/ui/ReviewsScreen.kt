package io.kharcha.nativeapp.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaInitialTile
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.KharchaStatTile
import io.kharcha.nativeapp.ui.design.pressScale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

data class ReviewsUiState(
    val isLoading: Boolean = true,
    val period: PeriodKind = PeriodKind.MONTH,
    val offset: Int = 0,
    val review: PeriodReviewResult? = null,
    val error: String? = null,
    /** Rows of the current period, filtered for the PDF report. */
    val reportTransactions: List<ReportTransaction> = emptyList(),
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
    private var reportRows: List<ReportTransaction> = emptyList()
    private var loadJob: Job? = null

    init {
        load()
        viewModelScope.launch {
            repository.transactionRevisions.drop(1).collect { refresh() }
        }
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
                val stored = withContext(ioDispatcher) { repository.liveTransactions() }
                transactions = stored.map { it.toPeriodReviewTx() }
                reportRows = stored.map { it.toReportTransaction() }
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
        val reportTransactions = reportRowsForPeriod(reportRows, review.startMs, review.endMs)
        _uiState.update {
            it.copy(
                isLoading = false,
                review = review,
                error = null,
                reportTransactions = reportTransactions,
            )
        }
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

private fun StoredTransaction.toReportTransaction(): ReportTransaction = ReportTransaction(
    timestampMs = timestampMs,
    merchant = merchant,
    category = category,
    isIncome = isIncome,
    amountPaise = amountPaise,
    paymentMethod = paymentMethod,
    isDeleted = isDeleted,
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingPdfReport by remember { mutableStateOf<PeriodReport?>(null) }
    var confirmPdfExport by remember { mutableStateOf(false) }
    var pdfBusy by remember { mutableStateOf(false) }
    var pdfStatus by remember { mutableStateOf<String?>(null) }
    var pdfError by remember { mutableStateOf<String?>(null) }

    val pdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(PERIOD_REPORT_MIME_TYPE),
    ) { uri ->
        val report = pendingPdfReport
        pendingPdfReport = null
        if (uri == null || report == null) {
            pdfBusy = false
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            pdfError = null
            pdfStatus = null
            try {
                val bytes = withContext(Dispatchers.IO) {
                    val buffer = ByteArrayOutputStream()
                    writePeriodReportPdf(report, paginateReport(reportLines(report)), buffer)
                    buffer.toByteArray()
                }
                val written = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open the chosen file for writing.")
                    stream.use { it.write(bytes) }
                    bytes.size
                }
                val name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                    ?: report.fileName
                pdfStatus = "Saved $name (${formatFileSize(written.toLong())})."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pdfError = e.message ?: "Could not create the PDF report."
            } finally {
                pdfBusy = false
            }
        }
    }

    fun launchPdfExport() {
        val report = pendingPdfReport ?: return
        pdfBusy = true
        pdfLauncher.launch(report.fileName)
    }

    fun requestPdfExport() {
        val review = uiState.review ?: return
        if (pdfBusy) return
        pdfError = null
        pdfStatus = null
        pendingPdfReport = buildPeriodReport(
            review = review,
            rows = uiState.reportTransactions,
            period = uiState.period,
            generatedAtMs = System.currentTimeMillis(),
            stealth = stealth,
        )
        if (stealth) confirmPdfExport = true else launchPdfExport()
    }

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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KharchaPill(
                        text = if (pdfBusy) "Preparing PDF…" else "Export PDF",
                        onClick = if (pdfBusy) null else ({ requestPdfExport() }),
                    )
                }
                pdfStatus?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                pdfError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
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
                    KharchaPill(text = "Retry", onClick = onRetry)
                }
            }
            uiState.isLoading -> KharchaEmptyState(
                title = "Loading…",
                subtitle = "Your period review will appear here.",
                modifier = Modifier.fillMaxWidth(),
            )
            uiState.error != null -> KharchaEmptyState(
                title = "Couldn't load reviews",
                subtitle = errorSubtitle("Couldn't load reviews", uiState.error),
                actionLabel = "Retry",
                onAction = onRetry,
                modifier = Modifier.fillMaxWidth(),
            )
            else -> KharchaEmptyState(
                title = "No review yet",
                subtitle = "Record a transaction to see a period review.",
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (confirmPdfExport) {
        AlertDialog(
            onDismissRequest = {
                confirmPdfExport = false
                pendingPdfReport = null
            },
            title = { Text("Export PDF with stealth on?") },
            text = { Text(PERIOD_REPORT_STEALTH_WARNING) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmPdfExport = false
                        launchPdfExport()
                    },
                ) {
                    Text("Export anyway")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        confirmPdfExport = false
                        pendingPdfReport = null
                    },
                ) {
                    Text("Cancel")
                }
            },
        )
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
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(999.dp),
        color = Color.Transparent,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            REVIEW_PERIODS.forEach { period ->
                val isSelected = period == selected
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .sizeIn(minHeight = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .semantics { this.selected = isSelected }
                        .clickable(role = Role.Tab) { onSelect(period) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = period.tabLabel(),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .width(18.dp)
                            .height(2.dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                            ),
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
        ReviewArrowButton(glyph = "‹", label = "Previous period", onClick = onPrevious)
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        ReviewArrowButton(glyph = "›", label = "Next period", enabled = canGoNext, onClick = onNext)
    }
}

/** 48dp icon target with press feedback; the glyph stays text so it scales with the font. */
@Composable
private fun ReviewArrowButton(
    glyph: String,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .pressScale(interactionSource = interaction, enabled = enabled)
            .clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, LocalKharchaExtraColors.current.hairline, MaterialTheme.shapes.extraLarge)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = glyph,
            style = MaterialTheme.typography.titleLarge,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            },
        )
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
    KharchaStatTile(
        label = "Spent",
        value = "",
        modifier = Modifier.fillMaxWidth(),
        valueContent = {
            Text(
                text = reviewAmountLabel(review.spentPaise, stealth),
                style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                modifier = Modifier.semantics {
                    contentDescription = reviewSpentAccessibilityLabel(review.spentPaise, stealth)
                },
            )
            Text(
                text = deltaText,
                style = MaterialTheme.typography.titleSmall,
                color = deltaColor,
                modifier = Modifier.padding(top = 6.dp),
            )
        },
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        KharchaStatTile(
            label = "Income recorded",
            value = reviewAmountLabel(review.incomePaise, stealth),
            modifier = Modifier.weight(1f),
            accent = extra.income,
        )
        KharchaStatTile(
            label = "Transactions",
            value = review.count.toString(),
            modifier = Modifier.weight(1f),
            accent = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ReviewChangesCard(entries: List<PeriodReviewEntry>, stealth: Boolean) {
    KharchaSectionHeader(title = "What changed most")
    if (entries.isEmpty()) {
        KharchaEmptyState(
            title = "No spending changes",
            subtitle = "Nothing shifted in this period. Try another period.",
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            reviewEntryRows(entries, stealth).forEach { row ->
                ReviewEntryRowView(row)
            }
        }
    }
}

@Composable
private fun ReviewEntryRowView(row: ReviewEntryRow) {
    val extra = LocalKharchaExtraColors.current
    KharchaCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KharchaInitialTile(text = row.tileLetter)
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
}
