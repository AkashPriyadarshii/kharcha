package io.kharcha.nativeapp.ui

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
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
import io.kharcha.engine.StoredCardBill
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.AccountBalance
import io.kharcha.logic.AccountMergeTarget
import io.kharcha.logic.Money
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaBackHeader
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
import kotlinx.coroutines.flow.drop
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
 * Detail state for one canonical account key. Read-only repository data
 * (balance, history, card bills); typed metadata and row writes come from
 * [AccountStore] in the route.
 */
class AccountDetailViewModel(
    private val repository: KharchaRepository,
    private val rawKey: String?,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _uiState = MutableStateFlow(AccountDetailUiState())
    val uiState: StateFlow<AccountDetailUiState> = _uiState.asStateFlow()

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
    settingsStore: SettingsStore? = null,
) {
    val viewModel: AccountDetailViewModel = viewModel(
        factory = accountDetailViewModelFactory(repository, rawKey),
    )
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val store = remember(settingsStore) { AccountStore(settingsStore) }
    val storedAccounts by remember(store) { store.accountsFlow() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val accountRow = storedAccounts.firstOrNull { it.key == uiState.key }
    val scope = rememberCoroutineScope()
    val key = uiState.key
    AccountDetailScreen(
        uiState = uiState,
        onBack = onBack,
        modifier = modifier,
        stealth = stealth,
        accountRow = accountRow,
        mergeTargets = storedAccounts.filter { it.key != key },
        onTypeChange = { type ->
            if (key != null) scope.launch { store.upsert(AccountUpsert(key = key, type = type)) }
        },
        onActiveChange = { active ->
            if (key != null) scope.launch { store.setActive(key, active) }
        },
        onSaveCard = { creditLimitPaise, statementDay ->
            if (key != null) {
                scope.launch {
                    store.upsert(
                        AccountUpsert(
                            key = key,
                            creditLimitPaise = creditLimitPaise,
                            statementDay = statementDay,
                            setCreditLimit = true,
                            setStatementDay = true,
                        ),
                    )
                }
            }
        },
        onRemove = {
            if (key != null) {
                // Navigate only after the write completes: the route's scope is
                // cancelled when the screen leaves composition.
                scope.launch {
                    store.remove(key)
                    onBack()
                }
            } else {
                onBack()
            }
        },
        onMerge = { targetKey ->
            val target = storedAccounts.firstOrNull { it.key == targetKey }
            if (key != null && target != null) {
                scope.launch {
                    store.merge(
                        fromKey = key,
                        to = AccountMergeTarget(bankName = target.bankName, accountMask = target.accountMask),
                    )
                    withContext(Dispatchers.IO) {
                        repository.rekeyAccount(key, target.key)
                    }
                    viewModel.refresh()
                }
            }
        },
    )
}

@Composable
fun AccountDetailScreen(
    uiState: AccountDetailUiState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    stealth: Boolean = false,
    accountRow: AccountRow? = null,
    mergeTargets: List<AccountRow> = emptyList(),
    onTypeChange: (AccountType) -> Unit = {},
    onActiveChange: (Boolean) -> Unit = {},
    onSaveCard: (creditLimitPaise: Long?, statementDay: Long?) -> Unit = { _, _ -> },
    onRemove: () -> Unit = {},
    onMerge: (String) -> Unit = {},
) {
    val selectedType = accountRow?.type ?: AccountType.UNKNOWN
    var confirmRemove by rememberSaveable(accountRow?.key) { mutableStateOf(false) }
    var mergeVisible by rememberSaveable { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        KharchaBackHeader(
            title = uiState.label,
            onBack = onBack,
            modifier = Modifier.padding(top = 8.dp),
        )
        when {
            uiState.error != null -> KharchaEmptyState(
                title = "Account unavailable",
                subtitle = errorSubtitle("Account unavailable", uiState.error),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            uiState.isLoading -> Column(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(3) { KharchaSkeleton(height = 80.dp) }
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
                    AccountIdentityCard(uiState = uiState, accountRow = accountRow)
                }
                item {
                    AccountBalanceTiles(uiState = uiState, stealth = stealth)
                }

                item {
                    KharchaSectionHeader(title = "Account type")
                    KharchaCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                AccountType.entries.forEach { option ->
                                    FilterChip(
                                        selected = selectedType == option,
                                        onClick = { onTypeChange(option) },
                                        label = { Text(typeBadgeLabel(option)) },
                                    )
                                }
                            }
                            if (accountRow?.inferred == true && selectedType == AccountType.UNKNOWN) {
                                Text(
                                    text = "Detected from your transactions. Choose a type - we won't guess it.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                if (selectedType == AccountType.CARD || selectedType == AccountType.LOAN) {
                    item {
                        CardLoanEditor(accountRow = accountRow, onSave = onSaveCard)
                    }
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
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (accountRow != null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "Active",
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Switch(
                                        checked = accountRow.active,
                                        onCheckedChange = onActiveChange,
                                    )
                                }
                            }
                            Text(
                                text = "Removing this account removes only its saved details. Its transactions stay in your ledger.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (accountRow != null) {
                                OutlinedButton(
                                    onClick = {
                                        if (confirmRemove) onRemove() else confirmRemove = true
                                    },
                                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                                ) {
                                    Text(if (confirmRemove) "Tap again to remove" else "Remove account")
                                }
                            }
                            if (accountRow != null && mergeTargets.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = { mergeVisible = true },
                                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                                ) {
                                    Text("Merge into another account")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (mergeVisible && accountRow != null) {
        MergeAccountsDialog(
            accounts = listOf(accountRow) + mergeTargets,
            sourceKey = accountRow.key,
            onSourceChange = null,
            onDismiss = { mergeVisible = false },
            onMerge = { _, to ->
                onMerge(to.key)
                mergeVisible = false
            },
        )
    }
}

@Composable
private fun AccountIdentityCard(uiState: AccountDetailUiState, accountRow: AccountRow?) {
    val kind = when (accountRow?.type) {
        AccountType.CARD -> AccountKind.CARD
        AccountType.LOAN -> AccountKind.LOAN
        else -> if (uiState.cardBills.isNotEmpty()) AccountKind.CARD else AccountKind.BANK
    }
    KharchaCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AccountBadge(
                kind = kind,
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

/** Rs text seed for a card field: "1000" or "1000.50", empty when absent. */
private fun rupeesInput(paise: Long?): String {
    if (paise == null || paise <= 0L) return ""
    val rupees = paise / 100
    val rem = (paise % 100).toInt()
    return if (rem == 0) "$rupees" else "$rupees.${rem.toString().padStart(2, '0').trimEnd('0')}"
}

/** Credit-limit + statement-day editor for card/loan rows (writes through the store). */
@Composable
private fun CardLoanEditor(accountRow: AccountRow?, onSave: (Long?, Long?) -> Unit) {
    var creditLimitText by rememberSaveable(accountRow?.key, accountRow?.creditLimitPaise) {
        mutableStateOf(rupeesInput(accountRow?.creditLimitPaise))
    }
    var statementDayText by rememberSaveable(accountRow?.key, accountRow?.statementDay) {
        mutableStateOf(accountRow?.statementDay?.toString().orEmpty())
    }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    fun save() {
        var creditLimitPaise: Long? = null
        if (creditLimitText.isNotBlank()) {
            val parsed = Money.parseRupeesToPaise(creditLimitText)
            if (parsed == null || parsed <= 0L) {
                error = "Enter a valid credit limit"
                return
            }
            creditLimitPaise = parsed
        }
        when (val parsedDay = parseStatementDayInput(statementDayText)) {
            StatementDayParse.Invalid -> error = "Enter a day from 1 to 28"
            is StatementDayParse.Ok -> {
                error = null
                onSave(creditLimitPaise, parsedDay.value?.toLong())
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KharchaSectionHeader(title = "Card details")
        KharchaCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = creditLimitText,
                    onValueChange = { text ->
                        creditLimitText = text.filter { it.isDigit() || it == '.' }
                        error = null
                    },
                    label = { Text("Credit limit (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = statementDayText,
                    onValueChange = { text ->
                        statementDayText = text.filter { it in '0'..'9' }.take(2)
                        error = null
                    },
                    label = { Text("Statement day") },
                    supportingText = { Text("Day of the month, 1 to 28.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Button(
                    onClick = { save() },
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                ) {
                    Text("Save")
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Min due ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val minDue = bill.minDuePaise
                    if (minDue == null) {
                        Text(
                            text = "—",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        MoneyText(
                            paise = minDue,
                            stealth = stealth,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = dueText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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
                Text(
                    text = merchantLabel,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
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
