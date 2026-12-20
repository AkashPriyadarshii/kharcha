package io.kharcha.nativeapp.ui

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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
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

data class NetWorthUiState(
    val isLoading: Boolean = true,
    val accounts: List<NetWorthAccount> = emptyList(),
    val error: String? = null,
)

/**
 * Net-worth state. The repository has no account listing method, so the
 * account rows are the same derived rows the Accounts screen uses
 * ([accountListRows]: live transactions + card bills), then fed through the
 * ported net-worth partition.
 */
class NetWorthViewModel(
    private val repository: KharchaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _uiState = MutableStateFlow(NetWorthUiState())
    val uiState: StateFlow<NetWorthUiState> = _uiState.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val accounts = withContext(ioDispatcher) {
                    accountListRows(
                        txs = repository.liveTransactions(),
                        cardBills = repository.cardBills(),
                        nowMs = nowMs(),
                    ).map(::netWorthAccountOf)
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
) {
    val viewModel: NetWorthViewModel = viewModel(factory = netWorthViewModelFactory(repository))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    NetWorthScreen(
        uiState = uiState,
        onOpenAccounts = onOpenAccounts,
        onBack = onBack,
        modifier = modifier,
    )
}

@Composable
fun NetWorthScreen(
    uiState: NetWorthUiState,
    onOpenAccounts: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    val summaries = remember(uiState.accounts) { netWorthSummariesByCurrency(uiState.accounts) }
    val headline = remember(uiState.accounts) { headlineNetWorth(uiState.accounts) }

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
                text = "Net worth",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
        }

        when {
            uiState.error != null -> ExpressiveEmptyState(
                title = "Couldn't load net worth",
                message = uiState.error,
            )
            uiState.isLoading && uiState.accounts.isEmpty() -> ExpressiveEmptyState(
                title = "Loading net worth…",
                message = "Balances from your accounts will appear here.",
            )
            summaries.isEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ExpressiveEmptyState(
                    title = "No balances yet",
                    message = "Balances appear here once a balance is captured for your accounts. Set account types in Accounts to classify them.",
                )
                TextButton(
                    onClick = onOpenAccounts,
                    modifier = Modifier.sizeIn(minHeight = 48.dp),
                ) {
                    Text("Go to Accounts")
                }
            }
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
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = if (stealth) {
                    "Net worth hidden"
                } else {
                    "Net worth ${formatNetWorthMoney(summary.netPaise)}"
                }
            },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(text = "Net worth", style = MaterialTheme.typography.labelLarge)
            Text(
                text = formatNetWorthMoney(summary.netPaise, stealth),
                style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
            )
            Text(
                text = netWorthAssetsLiabilitiesText(summary, stealth),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun PartialNotice() {
    Text(
        text = "Some money isn't classified yet — set account types in Accounts.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
private fun CurrencySection(summary: NetWorthCurrencySummary, stealth: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = summary.currency,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 4.dp),
        )
        SummaryLine(label = "Assets", value = formatNetWorthMoney(summary.assetsPaise, stealth))
        SummaryLine(label = "Liabilities", value = formatNetWorthMoney(summary.liabilitiesPaise, stealth))
        SummaryLine(label = "Net", value = formatNetWorthMoney(summary.netPaise, stealth))
        if (summary.unknownPaise > 0) {
            SummaryLine(label = "Uncategorised", value = formatNetWorthMoney(summary.unknownPaise, stealth))
        }
    }
}

@Composable
private fun SummaryLine(label: String, value: String) {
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
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
        )
    }
}
