package io.kharcha.nativeapp.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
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
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaProgressBar
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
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

private const val SHARE_SUMMARY_TITLE = "Kharcha period summary"
private const val SHARE_DIALOG_TITLE = "Share summary"
private const val SHARE_ERROR_COPY = "Couldn't open the share sheet."

data class ShareCardUiState(
    val isLoading: Boolean = true,
    val period: ShareCardPeriod = ShareCardPeriod.MONTH,
    val model: ShareCardModel? = null,
    val loadError: String? = null,
)

/**
 * Share-card data over the seam: reads [KharchaRepository.liveTransactions]
 * once on [Dispatchers.IO] and rebuilds the pure model when the period tab
 * changes (the anchor is fixed when the screen opens, like the JS `Date.now()`
 * state). No transaction field beyond amount/income/category/timestamp reaches
 * the model.
 */
class ShareCardViewModel(
    private val repository: KharchaRepository,
    initialPeriod: String?,
    private val stealth: Boolean,
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val anchorMs: Long = nowMsProvider()
    private val _uiState = MutableStateFlow(ShareCardUiState(period = ShareCardPeriod.parse(initialPeriod)))
    val uiState: StateFlow<ShareCardUiState> = _uiState.asStateFlow()

    private var transactions: List<ShareCardTx> = emptyList()
    private var loadJob: Job? = null

    init {
        load()
    }

    fun refresh() {
        load()
    }

    fun selectPeriod(period: ShareCardPeriod) {
        _uiState.update { it.copy(period = period) }
        // While a load is in flight the load's own rebuild reads the new period.
        if (!_uiState.value.isLoading) rebuild()
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadError = null) }
            try {
                transactions = withContext(ioDispatcher) {
                    repository.liveTransactions().map { it.toShareCardTx() }
                }
                rebuild()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, loadError = "Couldn't load your transactions.")
                }
            }
        }
    }

    private fun rebuild() {
        val model = buildShareCard(transactions, _uiState.value.period, anchorMs, stealth)
        _uiState.update { it.copy(isLoading = false, model = model) }
    }
}

fun shareCardViewModelFactory(
    repository: KharchaRepository,
    initialPeriod: String?,
    stealth: Boolean,
): ViewModelProvider.Factory =
    kharchaViewModelFactory { ShareCardViewModel(repository, initialPeriod, stealth) }

private fun StoredTransaction.toShareCardTx(): ShareCardTx = ShareCardTx(
    amountPaise = amountPaise,
    isIncome = isIncome,
    category = category,
    timestampMs = timestampMs,
    isDeleted = isDeleted,
    paymentMethod = paymentMethod,
)

/**
 * Route wrapper for the share card. [initialPeriod] is the raw nav argument
 * (`week` / `month` / `year`); unknown values fall back to Month.
 *
 * Stealth is a parameter rather than a store read: there is no native stealth
 * setting wired yet, so it defaults to false. When true every money figure on
 * the preview and in the shared text is masked by [formatShareMoney].
 */
@Composable
fun ShareCardRoute(
    repository: KharchaRepository,
    initialPeriod: String?,
    onBack: () -> Unit,
    stealth: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val viewModel: ShareCardViewModel = viewModel(
        factory = shareCardViewModelFactory(repository, initialPeriod, stealth),
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ShareCardScreen(
        uiState = uiState,
        onBack = onBack,
        stealth = stealth,
        onPeriodSelected = viewModel::selectPeriod,
        onRetry = viewModel::refresh,
        modifier = modifier,
    )
}

/**
 * Share-card screen: period tabs, the rendered card preview and the share
 * action. The plain-text summary is shared through `Intent.ACTION_SEND`.
 *
 * PNG gap: the JS route captures the preview to a PNG and shares it when image
 * sharing is available. This app's manifest declares no FileProvider (and this
 * file may not edit it), so there is no shareable `content://` URI for a cached
 * bitmap; only the text fallback is shared. A FileProvider in the manifest
 * would be the enabling seam.
 */
@Composable
fun ShareCardScreen(
    uiState: ShareCardUiState,
    onBack: () -> Unit,
    stealth: Boolean = false,
    onPeriodSelected: (ShareCardPeriod) -> Unit = {},
    onRetry: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var shareError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(uiState.period) { shareError = null }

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
            Text(text = "Share card", style = MaterialTheme.typography.headlineMedium)
        }

        SharePeriodTabs(selected = uiState.period, onSelect = onPeriodSelected)

        val model = uiState.model
        val loadError = uiState.loadError
        when {
            model != null -> {
                ShareCardPreview(
                    model = model,
                    stealth = stealth,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                KharchaPill(
                    text = "Share",
                    selected = true,
                    onClick = {
                        shareError = if (shareSummaryText(context, model.shareText)) {
                            null
                        } else {
                            SHARE_ERROR_COPY
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { role = Role.Button },
                )
                Text(
                    text = shareCardFootnote(stealth),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                shareError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                loadError?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    KharchaPill(
                        text = "Retry",
                        onClick = onRetry,
                        modifier = Modifier.semantics { role = Role.Button },
                    )
                }
            }
            uiState.isLoading -> KharchaEmptyState(
                title = "Loading…",
                subtitle = "Your share card will appear here.",
                modifier = Modifier.fillMaxWidth(),
            )
            loadError != null -> KharchaEmptyState(
                title = "Couldn't load the share card",
                subtitle = loadError,
                actionLabel = "Retry",
                onAction = onRetry,
                modifier = Modifier.fillMaxWidth(),
            )
            else -> KharchaEmptyState(
                title = "Not enough for a share card yet",
                subtitle = shareCardEmptyCopy(stealth),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SharePeriodTabs(
    selected: ShareCardPeriod,
    onSelect: (ShareCardPeriod) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ShareCardPeriod.entries.forEach { period ->
            KharchaPill(
                text = period.label,
                selected = period == selected,
                selectable = true,
                onClick = { onSelect(period) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * The card preview, mirroring `src/components/ShareCard.tsx`. Only aggregate
 * figures from [ShareCardModel] are rendered and every money string goes
 * through [formatShareMoney], so stealth masks the preview too.
 */
@Composable
private fun ShareCardPreview(
    model: ShareCardModel,
    stealth: Boolean,
    modifier: Modifier = Modifier,
) {
    val extra = LocalKharchaExtraColors.current
    val money = { paise: Long -> formatShareMoney(paise, stealth) }

    KharchaCard(
        modifier = modifier.widthIn(max = 420.dp),
        contentPadding = PaddingValues(24.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = model.appName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(text = model.periodLabel, style = MaterialTheme.typography.headlineMedium)
                Text(
                    text = model.rangeLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            KharchaCard(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                contentPadding = PaddingValues(16.dp),
            ) {
                Text(
                    text = "SPENT",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = money(model.spentPaise),
                    style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
                )
                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShareStat(
                        value = money(model.incomePaise),
                        label = "Income recorded",
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .width(1.dp)
                            .height(30.dp)
                            .background(extra.hairline),
                    )
                    ShareStat(
                        value = model.txCount.toString(),
                        label = "Transactions",
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                KharchaSectionHeader(title = "Top categories")
                model.topCategories.forEach { row ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = row.category,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "${row.sharePctFloored}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.End,
                                modifier = Modifier.widthIn(min = 40.dp),
                            )
                            Text(
                                text = money(row.spentPaise),
                                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                textAlign = TextAlign.End,
                                modifier = Modifier.widthIn(min = 72.dp),
                            )
                        }
                        KharchaProgressBar(fraction = row.sharePctFloored / 100f)
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HorizontalDivider(color = extra.hairline)
                Text(
                    text = model.amountsNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = model.privacyNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun ShareStat(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = value, style = MaterialTheme.typography.titleMedium)
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Text fallback share (`Share.share` in the JS app); true when a chooser opened. */
private fun shareSummaryText(context: Context, message: String): Boolean {
    return try {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, SHARE_SUMMARY_TITLE)
            putExtra(Intent.EXTRA_TEXT, message)
        }
        val chooser = Intent.createChooser(send, SHARE_DIALOG_TITLE)
        if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
