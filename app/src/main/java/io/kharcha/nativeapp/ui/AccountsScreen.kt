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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import io.kharcha.data.AccountRow
import io.kharcha.data.AccountType
import io.kharcha.data.SettingsStore
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.AccountMergeTarget
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaBackHeader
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
import kotlinx.coroutines.flow.drop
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

    init {
        refresh()
        viewModelScope.launch {
            repository.transactionRevisions.drop(1).collect { refresh() }
        }
        viewModelScope.launch {
            repository.cardBillRevisions.drop(1).collect { refresh() }
        }
    }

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
    settingsStore: SettingsStore? = null,
    onOpenAccount: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
) {
    val viewModel: AccountsViewModel = viewModel(factory = accountsViewModelFactory(repository))
    val rawState by viewModel.uiState.collectAsStateWithLifecycle()
    val store = remember(settingsStore) { AccountStore(settingsStore) }
    val storedAccounts by remember(store) { store.accountsFlow() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val uiState = remember(rawState, storedAccounts) {
        rawState.copy(rows = mergeStoredAccountRows(storedAccounts, rawState.rows))
    }
    val scope = rememberCoroutineScope()
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var mergeSource by rememberSaveable { mutableStateOf<String?>(null) }
    var mergeNotice by remember { mutableStateOf<String?>(null) }
    var mergeNoticeIsError by remember { mutableStateOf(false) }

    AccountsScreen(
        uiState = uiState,
        onOpenAccount = onOpenAccount,
        onAddAccount = { showAdd = true },
        onMergeAccounts = if (storedAccounts.size >= 2) {
            { mergeSource = storedAccounts.first().key }
        } else {
            null
        },
        onBack = onBack,
        modifier = modifier,
        stealth = stealth,
        mergeNotice = mergeNotice,
        mergeNoticeIsError = mergeNoticeIsError,
        onRetry = viewModel::refresh,
    )
    if (showAdd) {
        AccountAddSheet(
            existingKeys = uiState.rows.map { it.key }.toSet(),
            onDismiss = { showAdd = false },
            onSave = { draft ->
                val isCardLoan =
                    draft.type == AccountFormType.CARD || draft.type == AccountFormType.LOAN
                scope.launch {
                    store.upsert(
                        AccountUpsert(
                            key = draft.key,
                            type = draft.type.toAccountType(),
                            creditLimitPaise = draft.creditLimitPaise,
                            statementDay = draft.statementDay?.toLong(),
                            setCreditLimit = isCardLoan,
                            setStatementDay = isCardLoan,
                        ),
                    )
                }
                null
            },
        )
    }
    val source = mergeSource
    if (source != null) {
        MergeAccountsDialog(
            accounts = storedAccounts,
            sourceKey = source,
            onSourceChange = { mergeSource = it },
            onDismiss = { mergeSource = null },
            onMerge = { from, to ->
                mergeSource = null
                mergeNotice = null
                mergeNoticeIsError = false
                scope.launch {
                    try {
                        val rowsChanged = store.merge(
                            fromKey = from.key,
                            to = AccountMergeTarget(bankName = to.bankName, accountMask = to.accountMask),
                        )
                        try {
                            val moved = withContext(Dispatchers.IO) {
                                repository.rekeyAccount(from.key, to.key)
                            }
                            mergeNotice = if (rowsChanged == 0 && moved == 0) {
                                "Nothing to merge."
                            } else {
                                "Merged account details and moved $moved " +
                                    "transaction${if (moved == 1) "" else "s"}."
                            }
                            mergeNoticeIsError = false
                            viewModel.refresh()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            mergeNotice = "Merged saved account details, but couldn't move " +
                                "transactions. ${e.message ?: "Try again."}"
                            mergeNoticeIsError = true
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        mergeNotice = "Couldn't merge accounts. ${e.message ?: "Try again."}"
                        mergeNoticeIsError = true
                    }
                }
            },
        )
    }
}

/**
 * Merge picker over the persisted rows. Confirming a merge calls the route,
 * which combines the saved account details and re-keys the source account's
 * transactions (soft-deleted rows included) onto the target identity.
 */
@Composable
fun MergeAccountsDialog(
    accounts: List<AccountRow>,
    sourceKey: String,
    onSourceChange: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
    onMerge: (from: AccountRow, to: AccountRow) -> Unit,
) {
    var targetKey by rememberSaveable(sourceKey) { mutableStateOf<String?>(null) }
    val source = accounts.firstOrNull { it.key == sourceKey }
    val target = accounts.firstOrNull { it.key == targetKey }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Merge accounts") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("From", style = MaterialTheme.typography.labelLarge)
                if (onSourceChange == null) {
                    Text(
                        text = resolveAccountDisplay(sourceKey, source).label,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    accounts.forEach { row ->
                        MergeChoice(
                            label = resolveAccountDisplay(row.key, row).label,
                            selected = row.key == sourceKey,
                            onClick = { onSourceChange(row.key); targetKey = null },
                        )
                    }
                }
                Text("Into", style = MaterialTheme.typography.labelLarge)
                accounts.filter { it.key != sourceKey }.forEach { row ->
                    MergeChoice(
                        label = resolveAccountDisplay(row.key, row).label,
                        selected = row.key == targetKey,
                        onClick = { targetKey = row.key },
                    )
                }
                Text(
                    text = "Saved account details are combined and this account's " +
                        "transactions move to the account you pick.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (source != null && target != null) onMerge(source, target) },
                enabled = source != null && target != null,
            ) { Text("Merge") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun MergeChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    onMergeAccounts: (() -> Unit)? = null,
    mergeNotice: String? = null,
    mergeNoticeIsError: Boolean = false,
    onRetry: (() -> Unit)? = null,
) {
    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            KharchaBackHeader(
                title = "Accounts",
                onBack = onBack,
                modifier = Modifier.padding(top = 8.dp),
            )
            mergeNotice?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (mergeNoticeIsError) {
                        LocalKharchaExtraColors.current.warn
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            when {
                uiState.error != null -> KharchaEmptyState(
                    title = "Couldn't load accounts",
                    subtitle = errorSubtitle("Couldn't load accounts", uiState.error),
                    actionLabel = onRetry?.let { "Retry" },
                    onAction = onRetry,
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
                    if (onMergeAccounts != null) {
                        item {
                            KharchaCard(onClick = onMergeAccounts) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "Merge accounts",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        text = "Move saved details from one account to another",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    items(uiState.rows, key = { it.key }) { row ->
                        AccountRowItem(row = row, onClick = { onOpenAccount(row.key) }, stealth = stealth)
                    }
                }
            }
        }
        if (uiState.error == null) {
            FloatingActionButton(
                onClick = onAddAccount,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = CircleShape,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .semantics { contentDescription = "Add account" },
            ) {
                Text(text = "+", style = MaterialTheme.typography.headlineMedium)
            }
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
        // A negative net total must never wear the income color: tone follows the
        // sign (same rule as Balance history), and the minus sign stays in the text.
        val totalColor = when {
            total > 0L -> extra.income
            total < 0L -> extra.spendOver
            else -> MaterialTheme.colorScheme.onSurface
        }
        KharchaStatTile(
            label = "In your accounts",
            value = formatAccountBalance(total, stealth),
            modifier = tileModifier,
            accent = totalColor,
            valueContent = {
                MoneyText(
                    paise = total,
                    stealth = stealth,
                    style = MaterialTheme.typography.headlineMedium,
                    color = totalColor,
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
    val kind = when (row.type) {
        AccountType.CARD -> AccountKind.CARD
        AccountType.LOAN -> AccountKind.LOAN
        else -> if (row.isCard) AccountKind.CARD else AccountKind.BANK
    }
    val subtitle = buildList {
        if (row.mask.isNotEmpty()) add("••${row.mask}")
        add(
            when (row.txCount) {
                0 -> "No activity yet"
                1 -> "1 transaction"
                else -> "${row.txCount} transactions"
            },
        )
        if (!row.active) add("Inactive")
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
                    AccountTypeBadge(kind = kind, label = accountBadgeLabel(row))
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

/** Tiny rail badge ("Bank"/"Card"/type label) that rides next to an account title. */
@Composable
private fun AccountTypeBadge(kind: AccountKind, label: String) {
    val container = when (kind) {
        AccountKind.CARD -> MaterialTheme.colorScheme.secondaryContainer
        AccountKind.LOAN -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val content = when (kind) {
        AccountKind.CARD -> MaterialTheme.colorScheme.onSecondaryContainer
        AccountKind.LOAN -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = content,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(container)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}
