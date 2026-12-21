package io.kharcha.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
import io.kharcha.nativeapp.ui.design.KharchaInitialTile
import io.kharcha.nativeapp.ui.design.KharchaSkeleton
import io.kharcha.nativeapp.ui.design.KharchaStatTile
import io.kharcha.nativeapp.ui.design.MoneyText
import io.kharcha.nativeapp.ui.icons.AccountKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AccountsUiState(
    val isLoading: Boolean = true,
    val rows: List<AccountListRow> = emptyList(),
    val error: String? = null,
)

/**
 * Accounts list state. The repository has no account listing method, so
 * rows are derived from live transactions plus card bills (see
 * [accountListRows]); balances come from the ported AccountBalance logic.
 */
class AccountsViewModel(
    private val repository: KharchaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _uiState = MutableStateFlow(AccountsUiState())
    val uiState: StateFlow<AccountsUiState> = _uiState.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val rows = withContext(ioDispatcher) {
                    accountListRows(
                        txs = repository.liveTransactions(),
                        cardBills = repository.cardBills(),
                        nowMs = nowMs(),
                    )
                }
                _uiState.value = AccountsUiState(isLoading = false, rows = rows)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.update { it.copy(isLoading = false, error = "Couldn't load accounts.") }
            }
        }
    }
}

fun accountsViewModelFactory(repository: KharchaRepository): ViewModelProvider.Factory =
    kharchaViewModelFactory { AccountsViewModel(repository) }

@Composable
fun AccountsRoute(
    repository: KharchaRepository,
    onOpenAccount: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    val viewModel: AccountsViewModel = viewModel(factory = accountsViewModelFactory(repository))
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showAdd by rememberSaveable { mutableStateOf(false) }
    AccountsScreen(
        uiState = uiState,
        onOpenAccount = onOpenAccount,
        onAddAccount = { showAdd = true },
        onBack = onBack,
        modifier = modifier,
        stealth = stealth,
    )
    if (showAdd) {
        AccountAddSheet(
            existingKeys = uiState.rows.map { it.key }.toSet(),
            onDismiss = { showAdd = false },
            // No account insert method on KharchaRepository yet, so the
            // sheet stays open with an honest message instead of faking a save.
            onSave = { _ -> "Can't save yet: account storage isn't in this build." },
        )
    }
}

@Composable
fun AccountsScreen(
    uiState: AccountsUiState,
    onOpenAccount: (String) -> Unit,
    onAddAccount: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                    Text("Back")
                }
                Text(
                    text = "Accounts",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f),
                )
            }
            when {
                uiState.error != null -> KharchaEmptyState(
                    title = "Couldn't load accounts",
                    subtitle = uiState.error,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                uiState.isLoading && uiState.rows.isEmpty() -> Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    repeat(3) { KharchaSkeleton(height = 72.dp) }
                    Text(
                        text = "Loading accounts…",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Accounts found in your transactions will appear here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                uiState.rows.isEmpty() -> KharchaEmptyState(
                    title = "No accounts yet",
                    subtitle = "Accounts found in your transactions appear here. Add one yourself to get started.",
                    actionLabel = "Add account",
                    onAction = onAddAccount,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item {
                        TotalBalanceCard(rows = uiState.rows, stealth = stealth)
                    }
                    items(uiState.rows, key = { it.key }) { row ->
                        AccountRowItem(row = row, onClick = { onOpenAccount(row.key) }, stealth = stealth)
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = onAddAccount,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .semantics { contentDescription = "Add account" },
        ) {
            Text(text = "+", style = MaterialTheme.typography.headlineMedium)
        }
    }
}

@Composable
private fun TotalBalanceCard(rows: List<AccountListRow>, stealth: Boolean, modifier: Modifier = Modifier) {
    val extra = LocalKharchaExtraColors.current
    val hasBalance = rows.any { it.balancePaise != null }
    val total = totalBalancePaise(rows)
    val tileModifier = modifier.fillMaxWidth().padding(vertical = 8.dp)
    if (hasBalance) {
        KharchaStatTile(
            label = "In your accounts",
            value = formatAccountBalance(total, stealth),
            modifier = tileModifier,
            accent = extra.income,
            valueContent = {
                MoneyText(
                    paise = total,
                    stealth = stealth,
                    style = MaterialTheme.typography.headlineMedium,
                    color = extra.income,
                )
            },
        )
    } else {
        KharchaStatTile(
            label = "In your accounts",
            value = "No balance reported",
            modifier = tileModifier,
            accent = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun AccountRowItem(
    row: AccountListRow,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    val kind = if (row.isCard) AccountKind.CARD else AccountKind.BANK
    val subtitle = buildList {
        if (row.mask.isNotEmpty()) add("••${row.mask}")
        add(if (row.txCount == 1) "1 transaction" else "${row.txCount} transactions")
    }.joinToString(" · ")
    KharchaCard(
        onClick = onClick,
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = "${row.label}${if (row.mask.isNotEmpty()) " ending ${row.mask}" else ""}, " +
                "balance ${formatAccountBalance(row.balancePaise, stealth)}, ${row.currency}. Tap for details."
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KharchaInitialTile(
                text = row.label,
                tint = if (row.isCard) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = row.label,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    AccountTypeBadge(kind = kind)
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                val balance = row.balancePaise
                if (balance == null) {
                    Text(
                        text = "No balance",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    MoneyText(
                        paise = balance,
                        stealth = stealth,
                        color = if (balance < 0L) {
                            LocalKharchaExtraColors.current.spendOver
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
                Text(
                    text = row.currency,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Tiny rail badge ("Bank"/"Card") that rides next to an account title. */
@Composable
private fun AccountTypeBadge(kind: AccountKind) {
    val container = when (kind) {
        AccountKind.CARD -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val content = when (kind) {
        AccountKind.CARD -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    Text(
        text = when (kind) {
            AccountKind.CARD -> "Card"
            AccountKind.LOAN -> "Loan"
            AccountKind.BANK -> "Bank"
        },
        style = MaterialTheme.typography.labelSmall,
        color = content,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(container)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}
