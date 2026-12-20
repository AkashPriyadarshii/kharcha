package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import io.kharcha.engine.StoredCardBill
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.AccountBalance
import io.kharcha.logic.Money
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.icons.AccountBadge
import io.kharcha.nativeapp.ui.icons.AccountKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AccountDetailUiState(
    val isLoading: Boolean = true,
    val key: String? = null,
    val label: String = "Account",
    val mask: String = "",
    val balancePaise: Long? = null,
    val history: List<AccountHistoryGroup> = emptyList(),
    val cardBills: List<StoredCardBill> = emptyList(),
    val error: String? = null,
)

/**
 * Detail state for one canonical account key. Read-only: the repository
 * exposes no account row writes, so type/rename/merge/remove are reported
 * as gaps in the UI instead of being faked.
 */
class AccountDetailViewModel(
    private val repository: KharchaRepository,
    private val rawKey: String?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _uiState = MutableStateFlow(AccountDetailUiState())
    val uiState: StateFlow<AccountDetailUiState> = _uiState.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val state = withContext(ioDispatcher) {
                    val now = nowMs()
                    val canonical = resolveCanonicalAccountKey(rawKey)
                    val txs = repository.liveTransactions()
                    val bills = repository.cardBills()
                    val balances = AccountBalance.derivedBalancesByAccount(txs.map(::balanceTxLike), now)
                    AccountDetailUiState(
                        isLoading = false,
                        key = canonical,
                        label = resolveAccountLabel(canonical),
                        mask = resolveAccountMask(canonical),
                        balancePaise = canonical?.let { balances[it] },
                        history = if (canonical == null) {
                            emptyList()
                        } else {
                            groupHistoryByDay(accountHistory(txs, canonical), now)
                        },
                        cardBills = canonical?.let { matchingCardBills(bills, it) }.orEmpty(),
                        error = if (canonical == null) "This account link is invalid." else null,
                    )
                }
                _uiState.value = state
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoading = false, error = "Couldn't load this account.") }
            }
        }
    }
}

fun accountDetailViewModelFactory(
    repository: KharchaRepository,
    rawKey: String?,
): ViewModelProvider.Factory = kharchaViewModelFactory { AccountDetailViewModel(repository, rawKey) }

@Composable
fun AccountDetailRoute(
    repository: KharchaRepository,
    rawKey: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val viewModel: AccountDetailViewModel = viewModel(
        factory = accountDetailViewModelFactory(repository, rawKey),
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    AccountDetailScreen(uiState = uiState, onBack = onBack, modifier = modifier)
}

@Composable
fun AccountDetailScreen(
    uiState: AccountDetailUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extra = LocalKharchaExtraColors.current
    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text("Back")
            }
            Text(
                text = uiState.label,
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
        }
        when {
            uiState.error != null -> ExpressiveEmptyState(
                title = "Account unavailable",
                message = uiState.error,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            uiState.isLoading -> ExpressiveEmptyState(
                title = "Loading account…",
                message = "Balance and history will appear here.",
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AccountBadge(
                                    kind = if (uiState.cardBills.isNotEmpty()) AccountKind.CARD else AccountKind.BANK,
                                    label = uiState.label,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = uiState.label, style = MaterialTheme.typography.titleMedium)
                                    if (uiState.mask.isNotEmpty()) {
                                        Text(
                                            text = "••${uiState.mask}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            Text(
                                text = formatAccountBalance(uiState.balancePaise),
                                style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
                                color = if ((uiState.balancePaise ?: 0L) < 0L) extra.spendOver else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "INR · derived from your latest balance snapshot",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                if (uiState.cardBills.isNotEmpty()) {
                    item {
                        Text(
                            text = "Card bills",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                        )
                    }
                    items(uiState.cardBills, key = { "bill-${it.id}" }) { bill ->
                        CardBillRow(bill = bill)
                    }
                }

                item {
                    Text(
                        text = "History",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                    )
                }
                if (uiState.history.isEmpty()) {
                    item {
                        Text(
                            text = "No transactions for this account yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                uiState.history.forEach { group ->
                    item(key = "day-${group.dayLabel}") {
                        Text(
                            text = group.dayLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                        )
                    }
                    items(group.rows, key = { it.id }) { row ->
                        AccountHistoryRowItem(row = row)
                    }
                }

                item {
                    HorizontalDivider(color = extra.hairline, modifier = Modifier.padding(vertical = 12.dp))
                    Text(
                        text = "Account actions",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Not available yet: the repository has no account write methods (rename, merge, remove, type changes).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Rename account", "Merge into another account", "Remove account").forEach { label ->
                            OutlinedButton(
                                onClick = {},
                                enabled = false,
                                modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                            ) {
                                Text(label)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CardBillRow(bill: StoredCardBill, modifier: Modifier = Modifier) {
    val extra = LocalKharchaExtraColors.current
    val dueText = bill.dueMs?.let { " · due ${shortDate(it)}" }.orEmpty()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .sizeIn(minHeight = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "Card bill${bill.bankName?.let { " from $it" }.orEmpty()}$dueText"
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = bill.bankName?.takeIf { it.isNotBlank() } ?: "Card bill",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = "Min due ${bill.minDuePaise?.let { Money.formatPaise(it) } ?: "—"}$dueText",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = bill.totalDuePaise?.let { Money.formatPaise(it) } ?: "—",
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            color = extra.warn,
        )
    }
}

@Composable
private fun AccountHistoryRowItem(row: AccountHistoryRow, modifier: Modifier = Modifier) {
    val extra = LocalKharchaExtraColors.current
    val amount = historyAmountText(row)
    val merchantLabel = row.merchant.ifBlank { if (row.isTransfer) "Transfer" else "Transaction" }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .sizeIn(minHeight = 48.dp)
            .padding(vertical = 4.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "$merchantLabel, ${shortDate(row.timestampMs)}, " +
                    (if (row.isTransfer) "transfer, " else "") + amount
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AccountBadge(
            kind = AccountKind.BANK,
            label = if (row.isTransfer) "T" else merchantLabel,
            size = 32.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = merchantLabel, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(
                text = if (row.isTransfer) "Transfer" else row.category,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = amount,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            color = when {
                row.isTransfer -> MaterialTheme.colorScheme.onSurfaceVariant
                row.isIncome -> extra.income
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

private fun shortDate(timestampMs: Long): String =
    SimpleDateFormat("d MMM yyyy", Locale.forLanguageTag("en-IN")).format(Date(timestampMs))
