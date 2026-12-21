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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaInitialTile
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.KharchaSkeleton
import io.kharcha.nativeapp.ui.design.KharchaStatTile
import io.kharcha.nativeapp.ui.design.MoneyText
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
    stealth: Boolean = false,
) {
    val viewModel: AccountDetailViewModel = viewModel(
        factory = accountDetailViewModelFactory(repository, rawKey),
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    AccountDetailScreen(uiState = uiState, onBack = onBack, modifier = modifier, stealth = stealth)
}

@Composable
fun AccountDetailScreen(
    uiState: AccountDetailUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text("Back")
            }
        }
        when {
            uiState.error != null -> KharchaEmptyState(
                title = "Account unavailable",
                subtitle = uiState.error,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            uiState.isLoading -> Column(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(3) { KharchaSkeleton(height = 72.dp) }
                Text(text = "Loading account…", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Balance and history will appear here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    AccountIdentityCard(uiState = uiState)
                }
                item {
                    AccountBalanceTiles(uiState = uiState, stealth = stealth)
                }

                if (uiState.cardBills.isNotEmpty()) {
                    item {
                        KharchaSectionHeader(title = "Card bills")
                    }
                    items(uiState.cardBills, key = { "bill-${it.id}" }) { bill ->
                        CardBillRow(bill = bill, stealth = stealth)
                    }
                }

                item {
                    KharchaSectionHeader(title = "History")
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
                        KharchaSectionHeader(title = group.dayLabel)
                    }
                    items(group.rows, key = { it.id }) { row ->
                        AccountHistoryRowItem(row = row, stealth = stealth)
                    }
                }

                item {
                    KharchaSectionHeader(title = "Account actions")
                    KharchaCard {
                        Text(
                            text = "Not available yet: the repository has no account write methods (rename, merge, remove, type changes).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column(
                            modifier = Modifier.padding(top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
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
}

@Composable
private fun AccountIdentityCard(uiState: AccountDetailUiState) {
    KharchaCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AccountBadge(
                kind = if (uiState.cardBills.isNotEmpty()) AccountKind.CARD else AccountKind.BANK,
                label = uiState.label,
                size = 48.dp,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = uiState.label,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (uiState.mask.isNotEmpty()) {
                    Text(
                        text = "••${uiState.mask}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountBalanceTiles(uiState: AccountDetailUiState, stealth: Boolean) {
    val extra = LocalKharchaExtraColors.current
    val balance = uiState.balancePaise
    val cardDue = uiState.cardBills.mapNotNull { it.totalDuePaise }.takeIf { it.isNotEmpty() }?.sum()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (balance == null) {
            KharchaStatTile(
                label = "Balance",
                value = "No balance",
                modifier = Modifier.weight(1f),
                footnote = "INR · derived from your latest balance snapshot",
            )
        } else {
            KharchaStatTile(
                label = "Balance",
                value = formatAccountBalance(balance, stealth),
                modifier = Modifier.weight(1f),
                footnote = "INR · derived from your latest balance snapshot",
                accent = if (balance < 0L) extra.spendOver else MaterialTheme.colorScheme.primary,
                valueContent = {
                    MoneyText(
                        paise = balance,
                        stealth = stealth,
                        style = MaterialTheme.typography.headlineMedium,
                        color = if (balance < 0L) extra.spendOver else MaterialTheme.colorScheme.onSurface,
                    )
                },
            )
        }
        if (cardDue != null) {
            KharchaStatTile(
                label = "Card due",
                value = if (stealth) "•••••" else Money.formatPaise(cardDue),
                modifier = Modifier.weight(1f),
                accent = extra.warn,
                valueContent = {
                    MoneyText(
                        paise = cardDue,
                        stealth = stealth,
                        style = MaterialTheme.typography.headlineMedium,
                        color = extra.warn,
                    )
                },
            )
        }
    }
}

@Composable
private fun CardBillRow(bill: StoredCardBill, stealth: Boolean, modifier: Modifier = Modifier) {
    val extra = LocalKharchaExtraColors.current
    val dueText = bill.dueMs?.let { " · due ${shortDate(it)}" }.orEmpty()
    KharchaCard(modifier = modifier) {
        Row(
            modifier = Modifier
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
                    text = "Min due ${bill.minDuePaise?.let { if (stealth) "•••••" else Money.formatPaise(it) } ?: "—"}$dueText",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val total = bill.totalDuePaise
            if (total == null) {
                Text(
                    text = "—",
                    style = MaterialTheme.typography.titleMedium,
                    color = extra.warn,
                )
            } else {
                MoneyText(paise = total, stealth = stealth, color = extra.warn)
            }
        }
    }
}

@Composable
private fun AccountHistoryRowItem(row: AccountHistoryRow, stealth: Boolean, modifier: Modifier = Modifier) {
    val extra = LocalKharchaExtraColors.current
    val amount = historyAmountText(row, stealth)
    val merchantLabel = row.merchant.ifBlank { if (row.isTransfer) "Transfer" else "Transaction" }
    KharchaCard(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .sizeIn(minHeight = 48.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = "$merchantLabel, ${shortDate(row.timestampMs)}, " +
                        (if (row.isTransfer) "transfer, " else "") + amount
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KharchaInitialTile(
                text = if (row.isTransfer) "T" else merchantLabel,
                size = 36.dp,
                modifier = Modifier.clearAndSetSemantics {},
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = merchantLabel, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(
                    text = if (row.isTransfer) "Transfer" else row.category,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MoneyText(
                paise = when {
                    row.isTransfer || row.isIncome -> row.amountPaise
                    else -> -row.amountPaise
                },
                stealth = stealth,
                isIncome = row.isIncome && !row.isTransfer,
                color = when {
                    row.isTransfer -> MaterialTheme.colorScheme.onSurfaceVariant
                    row.isIncome -> extra.income
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
}

private fun shortDate(timestampMs: Long): String =
    SimpleDateFormat("d MMM yyyy", Locale.forLanguageTag("en-IN")).format(Date(timestampMs))
