package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kharcha.data.BudgetKind
import io.kharcha.data.BudgetRow
import io.kharcha.data.ChallengeRow
import io.kharcha.data.GoalRow
import io.kharcha.data.SettingsStore
import io.kharcha.engine.api.KharchaRepository
import io.kharcha.logic.BillCadence
import io.kharcha.logic.TrackedBill
import io.kharcha.nativeapp.ui.design.KharchaBackHeader
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaInitialTile
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaProgressBar
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.MoneyText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Row mutations the screen delegates to the store (built by [PlanRoute]). */
data class PlanActions(
    val saveBill: (TrackedBill) -> Unit,
    val deleteBill: (String) -> Unit,
    val markBillPaid: (String, Long) -> Unit,
    val skipBill: (String) -> Unit,
    val saveGoal: (GoalRow) -> Unit,
    val deleteGoal: (String) -> Unit,
    val saveChallenge: (ChallengeRow) -> Unit,
    val deleteChallenge: (String) -> Unit,
    val saveBudget: (BudgetRow) -> Unit,
    val deleteBudget: (String) -> Unit,
)

/**
 * Plan route: wires the settings-backed [PlanStore], category limits and live
 * transactions into [PlanScreen]. [stealth] comes from the shell's PrivacyStore
 * (ADR-001), so masking stays a parameter rather than a global read.
 */
@Composable
fun PlanRoute(
    settingsStore: SettingsStore?,
    repository: KharchaRepository,
    onBack: () -> Unit,
    stealth: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val store = remember(settingsStore) { PlanStore(settingsStore) }
    val data by remember(store) { store.dataFlow() }
        .collectAsStateWithLifecycle(initialValue = PlanData())
    val categoryStore = remember(settingsStore) { CategoriesStore(settingsStore) }
    val registry by remember(categoryStore) { categoryStore.registryFlow() }
        .collectAsStateWithLifecycle(initialValue = CategoryRegistryState())
    val accountStore = remember(settingsStore) { AccountStore(settingsStore) }
    val accounts by remember(accountStore) { accountStore.accountsFlow() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val transactions by produceState(initialValue = emptyList<PlanTx>(), repository) {
        value = withContext(Dispatchers.IO) {
            repository.liveTransactions().map { tx ->
                PlanTx(
                    id = tx.id.toString(),
                    amountPaise = tx.amountPaise,
                    isIncome = tx.isIncome,
                    category = tx.category,
                    merchant = tx.merchant,
                    paymentMethod = tx.paymentMethod,
                    timestampMs = tx.timestampMs,
                    isDeleted = tx.isDeleted,
                )
            }
        }
    }

    // JS refreshes at local midnight and on app focus; here the clock ticks at
    // the next local midnight while the route is composed.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = System.currentTimeMillis()
            nowMs = now
            delay((nextMidnightMs(now) - now).coerceAtLeast(1_000L))
        }
    }

    val scope = rememberCoroutineScope()
    val actions = remember(store, scope) {
        PlanActions(
            saveBill = { bill -> scope.launch { store.saveBill(bill) } },
            deleteBill = { id -> scope.launch { store.deleteBill(id) } },
            markBillPaid = { id, paidMs -> scope.launch { store.markBillPaid(id, paidMs) } },
            skipBill = { id -> scope.launch { store.skipBillOccurrence(id) } },
            saveGoal = { goal -> scope.launch { store.saveGoal(goal) } },
            deleteGoal = { id -> scope.launch { store.deleteGoal(id) } },
            saveChallenge = { challenge -> scope.launch { store.saveChallenge(challenge) } },
            deleteChallenge = { id -> scope.launch { store.deleteChallenge(id) } },
            saveBudget = { budget -> scope.launch { store.saveBudget(budget) } },
            deleteBudget = { id -> scope.launch { store.deleteBudget(id) } },
        )
    }

    PlanScreen(
        data = data,
        categoryLimitsPaise = registry.limitsPaise,
        transactions = transactions,
        fundingAccountKeys = accounts.map { it.key },
        nowMs = nowMs,
        stealth = stealth,
        actions = actions,
        onBack = onBack,
        modifier = modifier,
    )
}

private sealed interface PlanDialog {
    data class Bill(val bill: TrackedBill?) : PlanDialog
    data class Goal(val goal: GoalRow?) : PlanDialog
    data class Challenge(val challenge: ChallengeRow?) : PlanDialog
    data class Budget(val budget: BudgetRow?) : PlanDialog
    data class MarkPaid(val bill: TrackedBill) : PlanDialog
    data class GoalLink(val goal: GoalRow) : PlanDialog
}

@Composable
fun PlanScreen(
    data: PlanData,
    categoryLimitsPaise: Map<String, Any?>,
    transactions: List<PlanTx>,
    nowMs: Long,
    stealth: Boolean,
    actions: PlanActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    fundingAccountKeys: List<String> = emptyList(),
) {
    var tab by remember { mutableStateOf(PlanTab.BILLS) }
    var dialog by remember { mutableStateOf<PlanDialog?>(null) }
    var detailGoalId by remember { mutableStateOf<String?>(null) }
    var historyBudgetId by remember { mutableStateOf<String?>(null) }

    val groups = remember(data.trackedBills, nowMs) { billGroups(data.trackedBills, nowMs) }
    val goals = remember(data.goals) { sortedGoals(data.goals) }
    val challenges = remember(data.challenges) { sortedChallenges(data.challenges) }
    val budgets = remember(data.budgets, categoryLimitsPaise) {
        budgetGroups(data.budgets, categoryLimitsPaise)
    }
    val txById = remember(transactions) { transactions.associateBy { it.id } }
    val detailGoal = detailGoalId?.let { id -> goals.firstOrNull { it.id == id } }
    val historyBudget = historyBudgetId?.let { id ->
        (budgets.limits + budgets.expected + budgets.target).firstOrNull { it.id == id }
    }

    if (detailGoal == null && historyBudget != null) {
        BudgetHistoryScreen(
            budget = historyBudget,
            transactions = transactions,
            onBack = { historyBudgetId = null },
            modifier = modifier,
            nowMs = nowMs,
            stealth = stealth,
        )
    } else if (detailGoal != null) {
        val goal = detailGoal
        GoalDetailScreen(
            goal = goal,
            txById = txById,
            nowMs = nowMs,
            stealth = stealth,
            onBack = { detailGoalId = null },
            onEdit = { dialog = PlanDialog.Goal(goal) },
            onDelete = {
                actions.deleteGoal(goal.id)
                detailGoalId = null
            },
            onAddContribution = { dialog = PlanDialog.GoalLink(goal) },
            onRemoveContribution = { txId ->
                goalWithoutContribution(goal, txId)?.let(actions.saveGoal)
            },
            modifier = modifier,
        )
    } else Column(modifier = modifier.fillMaxSize()) {
        KharchaBackHeader(
            title = "Plan",
            onBack = onBack,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            trailing = {
                val addLabel = when (tab) {
                    PlanTab.BILLS -> "Add bill"
                    PlanTab.BUDGETS -> "Add budget"
                    PlanTab.GOALS -> "Add goal"
                    PlanTab.CHALLENGES -> "Add challenge"
                }
                KharchaPill(
                    text = "+",
                    selected = true,
                    onClick = {
                        dialog = when (tab) {
                            PlanTab.BILLS -> PlanDialog.Bill(null)
                            PlanTab.BUDGETS -> PlanDialog.Budget(null)
                            PlanTab.GOALS -> PlanDialog.Goal(null)
                            PlanTab.CHALLENGES -> PlanDialog.Challenge(null)
                        }
                    },
                    modifier = Modifier.semantics { contentDescription = addLabel },
                )
            },
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PlanTab.entries.forEach { entry ->
                KharchaPill(
                    text = entry.label,
                    selected = tab == entry,
                    selectable = true,
                    onClick = { tab = entry },
                )
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            when (tab) {
                PlanTab.BILLS -> BillsTab(
                    groups = groups,
                    stealth = stealth,
                    onEdit = { dialog = PlanDialog.Bill(it) },
                    onMarkPaid = { dialog = PlanDialog.MarkPaid(it) },
                )
                PlanTab.BUDGETS -> BudgetsTab(
                    groups = budgets,
                    transactions = transactions,
                    nowMs = nowMs,
                    stealth = stealth,
                    onEdit = { dialog = PlanDialog.Budget(it) },
                    onHistory = { historyBudgetId = it.id },
                )
                PlanTab.GOALS -> GoalsTab(
                    goals = goals,
                    txById = txById,
                    nowMs = nowMs,
                    stealth = stealth,
                    onOpen = { detailGoalId = it.id },
                    onLink = { dialog = PlanDialog.GoalLink(it) },
                )
                PlanTab.CHALLENGES -> ChallengesTab(
                    challenges = challenges,
                    transactions = transactions,
                    nowMs = nowMs,
                    stealth = stealth,
                    onEdit = { dialog = PlanDialog.Challenge(it) },
                )
            }
        }
    }

    when (val current = dialog) {
        null -> Unit
        is PlanDialog.Bill -> BillEditDialog(
            bill = current.bill,
            nowMs = nowMs,
            fundingAccountKeys = fundingAccountKeys,
            onDismiss = { dialog = null },
            onSave = { actions.saveBill(it); dialog = null },
            onDelete = current.bill?.let { bill ->
                { actions.deleteBill(bill.id); dialog = null }
            },
        )
        is PlanDialog.Goal -> GoalEditDialog(
            goal = current.goal,
            nowMs = nowMs,
            onDismiss = { dialog = null },
            onSave = { actions.saveGoal(it); dialog = null },
            onDelete = current.goal?.let { goal ->
                {
                    actions.deleteGoal(goal.id)
                    if (detailGoalId == goal.id) detailGoalId = null
                    dialog = null
                }
            },
        )
        is PlanDialog.Challenge -> ChallengeEditDialog(
            challenge = current.challenge,
            nowMs = nowMs,
            onDismiss = { dialog = null },
            onSave = { actions.saveChallenge(it); dialog = null },
            onDelete = current.challenge?.let { challenge ->
                { actions.deleteChallenge(challenge.id); dialog = null }
            },
        )
        is PlanDialog.Budget -> BudgetEditDialog(
            budget = current.budget,
            nowMs = nowMs,
            onDismiss = { dialog = null },
            onSave = { actions.saveBudget(it); dialog = null },
            onDelete = current.budget?.let { budget ->
                { actions.deleteBudget(budget.id); dialog = null }
            },
        )
        is PlanDialog.MarkPaid -> MarkPaidDialog(
            bill = current.bill,
            nowMs = nowMs,
            stealth = stealth,
            onDismiss = { dialog = null },
            onConfirm = { paidMs -> actions.markBillPaid(current.bill.id, paidMs); dialog = null },
            onSkip = { actions.skipBill(current.bill.id); dialog = null },
        )
        is PlanDialog.GoalLink -> AddToGoalSheet(
            goal = current.goal,
            goals = data.goals,
            transactions = transactions,
            nowMs = nowMs,
            stealth = stealth,
            onDismiss = { dialog = null },
            onSave = { updated -> actions.saveGoal(updated); dialog = null },
        )
    }
}

// ---- Tabs ----

@Composable
private fun BillsTab(
    groups: BillGroups,
    stealth: Boolean,
    onEdit: (TrackedBill) -> Unit,
    onMarkPaid: (TrackedBill) -> Unit,
) {
    if (groups.activeCount == 0) {
        EmptyTab("No bills tracked yet", "Tap + to track a bill and mark it paid when it lands.")
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (groups.overdue.isNotEmpty()) {
            item(key = "bills-overdue") { KharchaSectionHeader(title = "Overdue", count = groups.overdue.size) }
            items(groups.overdue, key = { it.id }) { bill ->
                BillCard(bill, groups.todayStartMs, stealth, { onMarkPaid(bill) }, { onEdit(bill) })
            }
        }
        if (groups.dueSoon.isNotEmpty()) {
            item(key = "bills-due-soon") { KharchaSectionHeader(title = "Due soon", count = groups.dueSoon.size) }
            items(groups.dueSoon, key = { it.id }) { bill ->
                BillCard(bill, groups.todayStartMs, stealth, { onMarkPaid(bill) }, { onEdit(bill) })
            }
        }
        if (groups.later.isNotEmpty()) {
            item(key = "bills-later") { KharchaSectionHeader(title = "Later", count = groups.later.size) }
            items(groups.later, key = { it.id }) { bill ->
                BillCard(bill, groups.todayStartMs, stealth, { onMarkPaid(bill) }, { onEdit(bill) })
            }
        }
    }
}

@Composable
private fun BudgetsTab(
    groups: PlanBudgetGroups,
    transactions: List<PlanTx>,
    nowMs: Long,
    stealth: Boolean,
    onEdit: (BudgetRow) -> Unit,
    onHistory: (BudgetRow) -> Unit,
) {
    if (groups.total == 0) {
        EmptyTab("No budgets yet", "Tap + to set a limit, an expected amount, or a target for a category.")
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        budgetSection("Limits", groups.limits, transactions, nowMs, stealth, onEdit, onHistory)
        budgetSection("Expected", groups.expected, transactions, nowMs, stealth, onEdit, onHistory)
        budgetSection("Target", groups.target, transactions, nowMs, stealth, onEdit, onHistory)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.budgetSection(
    title: String,
    rows: List<BudgetRow>,
    transactions: List<PlanTx>,
    nowMs: Long,
    stealth: Boolean,
    onEdit: (BudgetRow) -> Unit,
    onHistory: (BudgetRow) -> Unit,
) {
    if (rows.isEmpty()) return
    item(key = "budgets-$title") { KharchaSectionHeader(title = title, count = rows.size) }
    items(rows, key = { it.id }) { budget ->
        BudgetCard(budget, transactions, nowMs, stealth, { onEdit(budget) }, { onHistory(budget) })
    }
}

@Composable
private fun GoalsTab(
    goals: List<GoalRow>,
    txById: Map<String, PlanTx>,
    nowMs: Long,
    stealth: Boolean,
    onOpen: (GoalRow) -> Unit,
    onLink: (GoalRow) -> Unit,
) {
    if (goals.isEmpty()) {
        EmptyTab("No goals yet", "Tap + to set a target. Progress comes from linked transactions.")
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(goals, key = { it.id }) { goal ->
            GoalCard(
                goal = goal,
                txById = txById,
                nowMs = nowMs,
                stealth = stealth,
                onOpen = { onOpen(goal) },
                onLink = { onLink(goal) },
            )
        }
    }
}

@Composable
private fun ChallengesTab(
    challenges: List<ChallengeRow>,
    transactions: List<PlanTx>,
    nowMs: Long,
    stealth: Boolean,
    onEdit: (ChallengeRow) -> Unit,
) {
    if (challenges.isEmpty()) {
        EmptyTab(
            "No challenges yet",
            "Tap + to set a daily spending limit. Clean days are worked out from your real spending.",
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(challenges, key = { it.id }) { challenge ->
            ChallengeCard(challenge, transactions, nowMs, stealth) { onEdit(challenge) }
        }
    }
}

// ---- Rows ----

@Composable
private fun BillCard(
    bill: TrackedBill,
    todayStartMs: Long,
    stealth: Boolean,
    onMarkPaid: () -> Unit,
    onEdit: () -> Unit,
) {
    val label = dueLabel(bill, todayStartMs)
    val overdue = dayDiffFromToday(bill.nextDueMs, todayStartMs) < 0L
    KharchaCard(onClick = onEdit) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KharchaInitialTile(text = initialOf(bill.merchant))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = bill.merchant,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$label · ${bill.cadence.wire}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (overdue) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            MoneyText(paise = bill.amountPaise, stealth = stealth)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onMarkPaid) { Text("Mark paid") }
            TextButton(onClick = onEdit) {
                Text("Edit", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun GoalCard(
    goal: GoalRow,
    txById: Map<String, PlanTx>,
    nowMs: Long,
    stealth: Boolean,
    onOpen: () -> Unit,
    onLink: () -> Unit,
) {
    val view = remember(goal, txById, nowMs, stealth) { goalView(goal, txById, nowMs, stealth) }
    KharchaCard(onClick = onOpen) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KharchaInitialTile(text = initialOf(goal.name))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = goal.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = view.subText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MoneyText(paise = goal.targetPaise, stealth = stealth)
            KharchaPill(
                text = "+",
                selected = true,
                enabled = goal.active,
                onClick = onLink,
                modifier = Modifier.semantics {
                    contentDescription = if (goal.active) {
                        "Add transactions to ${goal.name}"
                    } else {
                        "Add transactions to ${goal.name} (disabled: goal is inactive)"
                    }
                },
            )
        }
        PlanProgressBar(pct = view.pctFloored, warn = false)
        if (!goal.active) {
            Text(
                text = "Inactive goal · linking transactions is disabled",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        view.paceText?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun ChallengeCard(
    challenge: ChallengeRow,
    transactions: List<PlanTx>,
    nowMs: Long,
    stealth: Boolean,
    onEdit: () -> Unit,
) {
    val view = remember(challenge, transactions, nowMs, stealth) {
        challengeView(challenge, transactions, nowMs, stealth)
    }
    KharchaCard(onClick = onEdit) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KharchaInitialTile(text = initialOf(challenge.name))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = challenge.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = view.statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (view.failed) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            MoneyText(paise = challenge.dailyLimitPaise, stealth = stealth)
        }
        PlanProgressBar(pct = view.pct, warn = view.failed)
        view.streakText?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun BudgetCard(
    budget: BudgetRow,
    transactions: List<PlanTx>,
    nowMs: Long,
    stealth: Boolean,
    onEdit: () -> Unit,
    onHistory: () -> Unit,
) {
    val view = remember(budget, transactions, nowMs, stealth) {
        budgetView(budget, transactions, nowMs, stealth)
    }
    KharchaCard(onClick = onEdit) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KharchaInitialTile(text = initialOf(budget.category))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = budget.category,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = view.subText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = view.amountText,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            )
            IconButton(onClick = onHistory, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                Icon(
                    imageVector = BudgetHistoryIcon,
                    contentDescription = "Budget history for ${budget.category}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        PlanProgressBar(pct = view.barPct, warn = view.statusText != null)
        view.statusText?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

// ---- Small pieces ----

@Composable
private fun EmptyTab(title: String, message: String) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        KharchaEmptyState(title = title, subtitle = message)
    }
}

@Composable
private fun PlanProgressBar(pct: Long, warn: Boolean) {
    KharchaProgressBar(
        fraction = pct.coerceIn(0L, 100L) / 100f,
        modifier = Modifier.padding(top = 12.dp),
        color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun KindChips(
    label: String,
    selected: BudgetKind,
    onSelect: (BudgetKind) -> Unit,
) {
    Text(text = label, style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BudgetKind.entries.forEach { kind ->
            FilterChip(
                selected = selected == kind,
                onClick = { onSelect(kind) },
                label = {
                    Text(
                        when (kind) {
                            BudgetKind.LIMIT -> "Limit"
                            BudgetKind.EXPECTED -> "Expected"
                            BudgetKind.TARGET -> "Target"
                        },
                    )
                },
            )
        }
    }
}

// ---- Edit dialogs ----

@Composable
private fun BillEditDialog(
    bill: TrackedBill?,
    nowMs: Long,
    onDismiss: () -> Unit,
    onSave: (TrackedBill) -> Unit,
    onDelete: (() -> Unit)?,
    fundingAccountKeys: List<String> = emptyList(),
) {
    var form by remember(bill, nowMs) { mutableStateOf(seedBillForm(bill, nowMs)) }
    var dueTouched by remember(bill, nowMs) { mutableStateOf(false) }
    val amountPaise = parseRupeesToPaise(form.amountText)
    val dueMs = parseBillDueText(form.dueText, bill?.nextDueMs ?: nowMs)
    val totalField = parseBillTotalPayments(form.totalPaymentsText)
    val fundingError = billFundingKeyError(form.fundingAccountKeyText)
    val fundingOptions = remember(fundingAccountKeys, form.fundingAccountKeyText) {
        billFundingOptions(fundingAccountKeys, form.fundingAccountKeyText)
    }
    // Built once per form change: validates every field and preserves the rest.
    val draft = remember(bill, form, nowMs) { applyBillForm(bill, form, nowMs) }
    val valid = draft != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (bill == null) "Track a bill" else "Edit bill") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = form.merchant,
                    onValueChange = { form = form.copy(merchant = it) },
                    label = { Text("Merchant") },
                    singleLine = true,
                    isError = form.merchant.trim().length > BILL_MERCHANT_MAX_LENGTH,
                    supportingText = if (form.merchant.trim().length > BILL_MERCHANT_MAX_LENGTH) {
                        { Text("Keep the merchant under $BILL_MERCHANT_MAX_LENGTH characters") }
                    } else {
                        null
                    },
                )
                OutlinedTextField(
                    value = form.amountText,
                    onValueChange = { form = form.copy(amountText = sanitizePlanRupeeInput(it)) },
                    label = { Text("Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    isError = form.amountText.isNotEmpty() && amountPaise == null,
                    supportingText = if (form.amountText.isNotEmpty() && amountPaise == null) {
                        { Text("Enter a valid amount above zero") }
                    } else {
                        null
                    },
                )
                Text("Repeats", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BillCadence.entries.forEach { option ->
                        FilterChip(
                            selected = form.cadence == option,
                            onClick = {
                                form = form.copy(cadence = option)
                                // JS reseeds a new bill's untouched due date on
                                // cadence change; an edited date is never stomped.
                                if (bill == null && !dueTouched) {
                                    form = form.copy(
                                        dueText = formatBillDueText(firstBillDueMs(option, nowMs)),
                                    )
                                }
                            },
                            label = { Text(option.wire) },
                        )
                    }
                }
                OutlinedTextField(
                    value = form.dueText,
                    onValueChange = {
                        dueTouched = true
                        form = form.copy(dueText = it)
                    },
                    label = { Text("Next due (YYYY-MM-DD)") },
                    singleLine = true,
                    isError = form.dueText.isNotEmpty() && dueMs == null,
                    supportingText = if (form.dueText.isNotEmpty() && dueMs == null) {
                        { Text("Enter the due date as YYYY-MM-DD") }
                    } else {
                        null
                    },
                )
                OutlinedTextField(
                    value = form.totalPaymentsText,
                    onValueChange = {
                        form = form.copy(
                            totalPaymentsText = it.filter(Char::isDigit)
                                .take(BILL_TOTAL_PAYMENTS_MAX_DIGITS),
                        )
                    },
                    label = { Text("Total payments (optional)") },
                    placeholder = { Text("Leave blank for open-ended") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    isError = !totalField.valid,
                    supportingText = if (!totalField.valid) {
                        { Text("Enter a whole number above zero, or leave blank") }
                    } else {
                        null
                    },
                )
                OutlinedTextField(
                    value = form.note,
                    onValueChange = { form = form.copy(note = it.take(BILL_NOTE_MAX_LENGTH)) },
                    label = { Text("Note (optional)") },
                    singleLine = true,
                )
                Text("Funding account", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = form.fundingAccountKeyText.isBlank(),
                        onClick = { form = form.copy(fundingAccountKeyText = "") },
                        label = { Text("None") },
                    )
                    fundingOptions.forEach { key ->
                        FilterChip(
                            selected = form.fundingAccountKeyText == key,
                            onClick = { form = form.copy(fundingAccountKeyText = key) },
                            label = { Text(billFundingLabel(key)) },
                        )
                    }
                }
                if (fundingError != null) {
                    Text(
                        text = fundingError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (bill != null) {
                    Text(
                        text = "Last paid: ${billLastPaidLabel(bill.lastPaidMs)} · " +
                            "${bill.paymentsMade} payment${if (bill.paymentsMade == 1L) "" else "s"} made",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = { draft?.let(onSave) },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun GoalEditDialog(
    goal: GoalRow?,
    nowMs: Long,
    onDismiss: () -> Unit,
    onSave: (GoalRow) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var name by remember(goal) { mutableStateOf(goal?.name ?: "") }
    var target by remember(goal) { mutableStateOf(planRupeesText(goal?.targetPaise)) }
    var targetDateText by remember(goal) {
        mutableStateOf(goal?.targetDateMs?.let { dateKeyOfLocal(it) } ?: "")
    }
    val targetPaise = parseRupeesToPaise(target)
    val targetDateMs = if (targetDateText.isBlank()) null else parseDateKeyToMs(targetDateText)
    val dateValid = targetDateText.isBlank() || targetDateMs != null
    val valid = name.isNotBlank() && targetPaise != null && dateValid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (goal == null) "New goal" else "Edit goal") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = target,
                    onValueChange = { target = sanitizePlanRupeeInput(it) },
                    label = { Text("Target (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    isError = target.isNotEmpty() && targetPaise == null,
                )
                OutlinedTextField(
                    value = targetDateText,
                    onValueChange = { targetDateText = it },
                    label = { Text("Target date (YYYY-MM-DD, optional)") },
                    singleLine = true,
                    isError = !dateValid,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    val amount = targetPaise ?: return@TextButton
                    onSave(
                        GoalRow(
                            id = goal?.id ?: planRowId("goal", nowMs),
                            name = name.trim(),
                            targetPaise = amount,
                            targetDateMs = targetDateMs,
                            createdAtMs = goal?.createdAtMs ?: nowMs,
                            linkedTxIds = goal?.linkedTxIds ?: emptyList(),
                            active = goal?.active ?: true,
                        ),
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun ChallengeEditDialog(
    challenge: ChallengeRow?,
    nowMs: Long,
    onDismiss: () -> Unit,
    onSave: (ChallengeRow) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var name by remember(challenge) { mutableStateOf(challenge?.name ?: "") }
    var limit by remember(challenge) { mutableStateOf(planRupeesText(challenge?.dailyLimitPaise)) }
    var graceText by remember(challenge) { mutableStateOf((challenge?.graceDaysAllowed ?: 0L).toString()) }
    var startText by remember(challenge) {
        mutableStateOf(dateKeyOfLocal(challenge?.startMs ?: nowMs))
    }
    var endText by remember(challenge) {
        mutableStateOf(dateKeyOfLocal(challenge?.endMs ?: (nowMs + 30 * PLAN_DAY_MS)))
    }
    val limitPaise = parseRupeesToPaise(limit)
    val startMs = parseDateKeyToMs(startText)
    val endMs = parseDateKeyToMs(endText)
    val grace = graceText.toLongOrNull()
    val rangeValid = startMs != null && endMs != null && endMs >= startMs &&
        endMs - startMs <= 366 * PLAN_DAY_MS
    val valid = name.isNotBlank() && limitPaise != null && grace != null &&
        grace in 0L..30L && rangeValid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (challenge == null) "New challenge" else "Edit challenge") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = limit,
                    onValueChange = { limit = sanitizePlanRupeeInput(it) },
                    label = { Text("Daily limit (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    isError = limit.isNotEmpty() && limitPaise == null,
                )
                OutlinedTextField(
                    value = graceText,
                    onValueChange = { graceText = it.filter(Char::isDigit) },
                    label = { Text("Grace days (0-30)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    isError = grace == null || grace !in 0L..30L,
                )
                OutlinedTextField(
                    value = startText,
                    onValueChange = { startText = it },
                    label = { Text("Start (YYYY-MM-DD)") },
                    singleLine = true,
                    isError = startText.isNotEmpty() && startMs == null,
                )
                OutlinedTextField(
                    value = endText,
                    onValueChange = { endText = it },
                    label = { Text("End (YYYY-MM-DD)") },
                    singleLine = true,
                    isError = endText.isNotEmpty() && endMs == null,
                )
                if (!rangeValid && startMs != null && endMs != null) {
                    Text(
                        text = "End must be on or after start, within 366 days.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    val dailyLimit = limitPaise ?: return@TextButton
                    val start = startMs ?: return@TextButton
                    val end = endMs ?: return@TextButton
                    val allowedGrace = grace ?: return@TextButton
                    onSave(
                        ChallengeRow(
                            id = challenge?.id ?: planRowId("challenge", nowMs),
                            name = name.trim(),
                            dailyLimitPaise = dailyLimit,
                            graceDaysAllowed = allowedGrace,
                            startMs = start,
                            endMs = end,
                            createdAtMs = challenge?.createdAtMs ?: nowMs,
                            active = challenge?.active ?: true,
                        ),
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun BudgetEditDialog(
    budget: BudgetRow?,
    nowMs: Long,
    onDismiss: () -> Unit,
    onSave: (BudgetRow) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var category by remember(budget) { mutableStateOf(budget?.category ?: "") }
    var kind by remember(budget) { mutableStateOf(budget?.kind ?: BudgetKind.LIMIT) }
    var amount by remember(budget) { mutableStateOf(planRupeesText(budget?.basePaise)) }
    var cycleText by remember(budget) { mutableStateOf((budget?.cycleStartDay ?: 1L).toString()) }
    var rollover by remember(budget) { mutableStateOf(budget?.rolloverEnabled ?: false) }
    val basePaise = parseRupeesToPaise(amount)
    val cycle = cycleText.toIntOrNull()?.takeIf { it in 1..28 } ?: 1
    val valid = category.isNotBlank() && basePaise != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (budget == null) "New budget" else "Edit budget") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it },
                    label = { Text("Category") },
                    singleLine = true,
                )
                KindChips(label = "Kind", selected = kind, onSelect = { kind = it })
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = sanitizePlanRupeeInput(it) },
                    label = { Text("Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    isError = amount.isNotEmpty() && basePaise == null,
                )
                OutlinedTextField(
                    value = cycleText,
                    onValueChange = { cycleText = it.filter(Char::isDigit) },
                    label = { Text("Cycle start day (1-28)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Roll unused amount", modifier = Modifier.weight(1f))
                    Switch(
                        checked = kind == BudgetKind.LIMIT && rollover,
                        onCheckedChange = { rollover = it },
                        enabled = kind == BudgetKind.LIMIT,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    val base = basePaise ?: return@TextButton
                    onSave(
                        BudgetRow(
                            id = budget?.id ?: planRowId("budget", nowMs),
                            category = category.trim(),
                            kind = kind,
                            basePaise = base,
                            rolloverEnabled = kind == BudgetKind.LIMIT && rollover,
                            cycleStartDay = cycle.toLong(),
                            createdAtMs = budget?.createdAtMs ?: nowMs,
                            active = budget?.active ?: true,
                        ),
                    )
                },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun MarkPaidDialog(
    bill: TrackedBill,
    nowMs: Long,
    stealth: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit,
    onSkip: () -> Unit,
) {
    val options = remember(bill, nowMs) { paidDateOptions(bill, nowMs) }
    var selectedMs by remember(bill, options) { mutableStateOf(options.firstOrNull()?.ms) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mark paid") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(bill.merchant, style = MaterialTheme.typography.titleMedium)
                MoneyText(
                    paise = bill.amountPaise,
                    stealth = stealth,
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = "${dueLabel(bill, startOfDayMs(nowMs))} · ${bill.cadence.wire}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (options.isEmpty()) {
                    Text(
                        text = "No valid paid date.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                options.forEach { option ->
                    FilterChip(
                        selected = selectedMs == option.ms,
                        onClick = { selectedMs = option.ms },
                        label = { Text(option.kind.label) },
                    )
                }
                TextButton(onClick = onSkip) { Text("Skip this occurrence") }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selectedMs != null,
                onClick = { selectedMs?.let(onConfirm) },
            ) { Text("Confirm paid") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

// ---- Goal transaction linking ----

private const val GOAL_LINK_PAGE = 50

/**
 * Funding picker for one goal, the clean-room port of `AddToGoalSheet`:
 * counted expenses can be ticked and their amounts become the goal's progress
 * (derived, never typed). Ticks live in a local draft, so dismissing discards
 * every change; Save validates the whole draft first, then persists through
 * [PlanStore.saveGoal] (which sanitizes again on write).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddToGoalSheet(
    goal: GoalRow,
    goals: List<GoalRow>,
    transactions: List<PlanTx>,
    nowMs: Long,
    stealth: Boolean,
    onDismiss: () -> Unit,
    onSave: (GoalRow) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val candidates = remember(transactions, nowMs) { goalLinkCandidates(transactions, nowMs) }
    val claimed = remember(goals, goal.id) { claimedGoalByTxId(goals, goal.id) }
    val txById = remember(transactions) { transactions.associateBy { it.id } }
    var draft by remember(goal.id) { mutableStateOf(seedGoalLinkDraft(goal, candidates)) }
    var search by remember(goal.id) { mutableStateOf("") }
    var renderLimit by remember(goal.id) { mutableIntStateOf(GOAL_LINK_PAGE) }
    var saveError by remember(goal.id) { mutableStateOf<String?>(null) }
    val rows = remember(candidates, draft, claimed, search) {
        goalLinkRows(candidates, draft, claimed, search)
    }
    val rendered = rows.take(renderLimit)
    val preview = remember(goal, draft, txById, nowMs, stealth) {
        goalLinkPreview(goal, draft, txById, nowMs, stealth)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Add transactions to ${goal.name}",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = "A transaction can fund one goal. Rows linked to another goal are disabled.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "${preview.subText} · ${draft.size} linked",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!goal.active) {
                Text(
                    text = "This goal is inactive. Reactivate it to add transactions.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            OutlinedTextField(
                value = search,
                onValueChange = {
                    search = it
                    renderLimit = GOAL_LINK_PAGE
                    saveError = null
                },
                label = { Text("Search by merchant") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (rows.isEmpty()) {
                Text(
                    text = if (candidates.isEmpty()) {
                        "No expenses to link yet"
                    } else {
                        "No transactions match your search"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(rendered, key = { it.tx.id }) { row ->
                        GoalLinkTxRow(
                            row = row,
                            nowMs = nowMs,
                            stealth = stealth,
                            onToggle = {
                                draft = toggleGoalLink(draft, row.tx.id, claimed)
                                saveError = null
                            },
                        )
                    }
                    if (rows.size > rendered.size) {
                        item(key = "goal-link-more") {
                            TextButton(
                                onClick = { renderLimit += GOAL_LINK_PAGE },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Show more · ${rendered.size} of ${rows.size}")
                            }
                        }
                    }
                }
            }
            saveError?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                    Text("Cancel")
                }
                TextButton(
                    onClick = {
                        when (val result = planGoalLinkSave(goal, draft, candidates, claimed)) {
                            is GoalLinkSaveResult.Error -> saveError = result.message
                            is GoalLinkSaveResult.Success -> onSave(result.save.updated)
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Save links")
                }
            }
        }
    }
}

@Composable
private fun GoalLinkTxRow(
    row: GoalLinkRow,
    nowMs: Long,
    stealth: Boolean,
    onToggle: () -> Unit,
) {
    val tx = row.tx
    val dateText = formatDateKey(dateKeyOfLocal(tx.timestampMs), nowMs)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .toggleable(
                value = row.checked,
                enabled = row.enabled,
                role = Role.Checkbox,
                onValueChange = { onToggle() },
            )
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = row.checked, onCheckedChange = null, enabled = row.enabled)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = tx.merchant.ifBlank { tx.category },
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (row.enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                text = "${tx.category} · $dateText",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            row.claimedByGoalName?.let { name ->
                Text(
                    text = "Linked to $name",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        MoneyText(
            paise = tx.amountPaise,
            stealth = stealth,
            style = MaterialTheme.typography.titleSmall,
        )
    }
}

private val BudgetHistoryIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "BudgetHistory",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            // Outer arc (counter-clockwise arrow stopping top-left)
            moveTo(4f, 12f)
            arcTo(8f, 8f, 0f, true, false, 6.3f, 6.3f)
            lineTo(4f, 8.6f)
            // Arrowhead
            moveTo(4f, 4.5f)
            verticalLineTo(8.6f)
            horizontalLineTo(8.1f)
            // Clock hands
            moveTo(12f, 8f)
            verticalLineTo(12f)
            lineTo(14.8f, 13.8f)
        }
    }.build()
}
