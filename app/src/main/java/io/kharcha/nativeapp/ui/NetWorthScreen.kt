package io.kharcha.nativeapp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.data.SettingsStore
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaBackHeader
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaProgressBar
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

data class NetWorthUiState(
    val isLoading: Boolean = true,
    val accounts: List<AccountListRow> = emptyList(),
    val error: String? = null,
)

/**
 * Net-worth state. The repository has no account listing method, so the
 * account rows are the same rows the Accounts screen uses
 * ([accountListRows]: live transactions + card bills), optionally joined with
 * the persisted account slice, then fed through the ported net-worth partition.
 */
class NetWorthViewModel(
    private val repository: KharchaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _uiState = MutableStateFlow(NetWorthUiState())
    val uiState: StateFlow<NetWorthUiState> = _uiState.asStateFlow()

    init {
        refresh()
        viewModelScope.launch { repository.transactionRevisions.drop(1).collect { refresh() } }
        viewModelScope.launch { repository.cardBillRevisions.drop(1).collect { refresh() } }
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val accounts = withContext(ioDispatcher) {
                    accountListRows(
                        txs = repository.liveTransactions(),
                        cardBills = repository.cardBills(),
                        nowMs = nowMs(),
                    )
                }
                _uiState.value = NetWorthUiState(isLoading = false, accounts = accounts)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoading = false, error = "Couldn't load net worth.") }
            }
        }
    }
}

fun netWorthViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { NetWorthViewModel(repository) }

@Composable
fun NetWorthRoute(
    repository: KharchaRepository,
    onOpenAccounts: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
    settingsStore: SettingsStore? = null,
) {
    val viewModel: NetWorthViewModel = viewModel(factory = netWorthViewModelFactory(repository))
    var showBalanceHistory by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showBalanceHistory) { showBalanceHistory = false }
    if (showBalanceHistory) {
        BalanceHistoryRoute(
            repository = repository,
            onBack = { showBalanceHistory = false },
            modifier = modifier,
            stealth = stealth,
        )
    } else {
        val rawState by viewModel.uiState.collectAsStateWithLifecycle()
        val store = remember(settingsStore) { AccountStore(settingsStore) }
        val storedAccounts by remember(store) { store.accountsFlow() }
            .collectAsStateWithLifecycle(initialValue = emptyList())
        val uiState = remember(rawState, storedAccounts) {
            rawState.copy(accounts = mergeStoredAccountRows(storedAccounts, rawState.accounts))
        }
        NetWorthScreen(
            uiState = uiState,
            onOpenAccounts = onOpenAccounts,
            onBack = onBack,
            onOpenBalanceHistory = { showBalanceHistory = true },
            modifier = modifier,
            stealth = stealth,
            onRetry = viewModel::refresh,
        )
    }
}

@Composable
fun NetWorthScreen(
    uiState: NetWorthUiState,
    onOpenAccounts: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
    onOpenBalanceHistory: () -> Unit = {},
    onRetry: (() -> Unit)? = null,
) {
    val summaries = remember(uiState.accounts) { netWorthSummariesFor(uiState.accounts) }
    val headline = remember(summaries) { summaries.singleOrNull() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        KharchaBackHeader(
            title = "Net worth",
            onBack = onBack,
        )

        KharchaPill(
            text = "Balance history",
            onClick = onOpenBalanceHistory,
        )

        when {
            uiState.error != null -> KharchaEmptyState(
                title = "Couldn't load net worth",
                subtitle = errorSubtitle("Couldn't load net worth", uiState.error),
                actionLabel = onRetry?.let { "Retry" },
                onAction = onRetry,
            )
            uiState.isLoading && uiState.accounts.isEmpty() -> Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(2) { KharchaSkeleton(height = 110.dp) }
                Text(
                    text = "Loading net worth…",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "Balances from your accounts will appear here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            summaries.isEmpty() -> KharchaEmptyState(
                title = "No balances yet",
                subtitle = "Balances appear here once a balance is captured for your accounts. Set account types in Accounts to classify them.",
                actionLabel = "Go to Accounts",
                onAction = onOpenAccounts,
            )
            else -> {
                headline?.let { summary -> NetWorthHeadlineCard(summary = summary, stealth = stealth) }
                if (summaries.any { it.partial }) PartialNotice()
                summaries.forEach { summary -> CurrencySection(summary = summary, stealth = stealth) }
            }
        }
    }
}

@Composable
private fun NetWorthHeadlineCard(summary: NetWorthCurrencySummary, stealth: Boolean) {
    val extra = LocalKharchaExtraColors.current
    val accent = if (summary.netPaise < 0L) extra.spendOver else MaterialTheme.colorScheme.primary
    KharchaStatTile(
        label = "Net worth",
        value = formatNetWorthMoney(summary.netPaise, stealth),
        footnote = netWorthAssetsLiabilitiesText(summary, stealth),
        accent = accent,
        valueContent = {
            MoneyText(
                paise = summary.netPaise,
                stealth = stealth,
                style = MaterialTheme.typography.headlineMedium,
                color = accent,
            )
        },
    )
}

@Composable
private fun PartialNotice() {
    Text(
        text = "Some money isn't classified yet — set account types in Accounts.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun CurrencySection(summary: NetWorthCurrencySummary, stealth: Boolean) {
    val extra = LocalKharchaExtraColors.current
    val exposure = summary.assetsPaise + summary.liabilitiesPaise
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        KharchaSectionHeader(title = summary.currency)
        KharchaCard {
            SummaryLine(
                label = "Assets",
                paise = summary.assetsPaise,
                stealth = stealth,
                color = if (summary.assetsPaise > 0L) extra.income else Color.Unspecified,
            )
            SummaryLine(
                label = "Liabilities",
                paise = summary.liabilitiesPaise,
                stealth = stealth,
                color = if (summary.liabilitiesPaise > 0L) extra.spendOver else Color.Unspecified,
            )
            SummaryLine(
                label = "Net",
                paise = summary.netPaise,
                stealth = stealth,
                color = if (summary.netPaise < 0L) extra.spendOver else MaterialTheme.colorScheme.onSurface,
            )
            if (summary.unknownPaise > 0) {
                SummaryLine(
                    label = "Uncategorised",
                    paise = summary.unknownPaise,
                    stealth = stealth,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (exposure > 0L) {
                KharchaProgressBar(
                    fraction = summary.assetsPaise.toFloat() / exposure.toFloat(),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun SummaryLine(
    label: String,
    paise: Long,
    stealth: Boolean,
    color: Color = Color.Unspecified,
) {
    Row(
        modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        MoneyText(paise = paise, stealth = stealth, color = color)
    }
}
