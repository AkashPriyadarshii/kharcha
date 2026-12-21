package io.kharcha.nativeapp.ui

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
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
import io.kharcha.logic.BillSchedule
import io.kharcha.logic.TrackedBill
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
 * transactions into [PlanScreen]. There is no stealth setting in the native
 * app yet, so [stealth] is an explicit parameter (default false) rather than a
 * made-up store key; a future appearance setting can pass it in.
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
    val transactions by produceState(initialValue = emptyList<PlanTx>(), repository) {
        value = withContext(Dispatchers.IO) {
            repository.liveTransactions().map { tx ->
                PlanTx(
                    id = tx.id.toString(),
                    amountPaise = tx.amountPaise,
                    isIncome = tx.isIncome,
                    category = tx.category,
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
) {
    var tab by remember { mutableStateOf(PlanTab.BILLS) }
    var dialog by remember { mutableStateOf<PlanDialog?>(null) }

    val groups = remember(data.trackedBills, nowMs) { billGroups(data.trackedBills, nowMs) }
    val goals = remember(data.goals) { sortedGoals(data.goals) }
    val challenges = remember(data.challenges) { sortedChallenges(data.challenges) }
    val budgets = remember(data.budgets, categoryLimitsPaise) {
        budgetGroups(data.budgets, categoryLimitsPaise)
    }
    val txById = remember(transactions) { transactions.associateBy { it.id } }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("Back") }
            Text(
                text = "Plan",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f),
            )
            val addLabel = when (tab) {
                PlanTab.BILLS -> "Add bill"
                PlanTab.BUDGETS -> "Add budget"
                PlanTab.GOALS -> "Add goal"
                PlanTab.CHALLENGES -> "Add challenge"
            }
            Button(
                onClick = {
                    dialog = when (tab) {
                        PlanTab.BILLS -> PlanDialog.Bill(null)
                        PlanTab.BUDGETS -> PlanDialog.Budget(null)
                        PlanTab.GOALS -> PlanDialog.Goal(null)
                        PlanTab.CHALLENGES -> PlanDialog.Challenge(null)
                    }
                },
                modifier = Modifier.semantics { contentDescription = addLabel },
            ) {
                Text("+")
            }
        }

        TabRow(selectedTabIndex = tab.ordinal) {
            PlanTab.entries.forEach { entry ->
                Tab(
                    selected = tab == entry,
                    onClick = { tab = entry },
                    text = { Text(entry.label) },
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
                )
                PlanTab.GOALS -> GoalsTab(
                    goals = goals,
                    txById = txById,
                    nowMs = nowMs,
                    stealth = stealth,
                    onEdit = { dialog = PlanDialog.Goal(it) },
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
                { actions.deleteGoal(goal.id); dialog = null }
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
            item(key = "bills-overdue") { SectionHeader("Overdue", groups.overdue.size) }
            items(groups.overdue, key = { it.id }) { bill ->
                BillCard(bill, groups.todayStartMs, stealth, { onMarkPaid(bill) }, { onEdit(bill) })
            }
        }
        if (groups.dueSoon.isNotEmpty()) {
            item(key = "bills-due-soon") { SectionHeader("Due soon", groups.dueSoon.size) }
            items(groups.dueSoon, key = { it.id }) { bill ->
                BillCard(bill, groups.todayStartMs, stealth, { onMarkPaid(bill) }, { onEdit(bill) })
            }
        }
        if (groups.later.isNotEmpty()) {
            item(key = "bills-later") { SectionHeader("Later", groups.later.size) }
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
) {
    if (groups.total == 0) {
        EmptyTab("No budgets yet", "Tap + to set a limit, an expected amount, or a target for a category.")
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        budgetSection("Limits", groups.limits, transactions, nowMs, stealth, onEdit)
        budgetSection("Expected", groups.expected, transactions, nowMs, stealth, onEdit)
        budgetSection("Target", groups.target, transactions, nowMs, stealth, onEdit)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.budgetSection(
    title: String,
    rows: List<BudgetRow>,
    transactions: List<PlanTx>,
    nowMs: Long,
    stealth: Boolean,
    onEdit: (BudgetRow) -> Unit,
) {
    if (rows.isEmpty()) return
    item(key = "budgets-$title") { SectionHeader(title, rows.size) }
    items(rows, key = { it.id }) { budget ->
        BudgetCard(budget, transactions, nowMs, stealth) { onEdit(budget) }
    }
}

@Composable
private fun GoalsTab(
    goals: List<GoalRow>,
    txById: Map<String, PlanTx>,
    nowMs: Long,
    stealth: Boolean,
    onEdit: (GoalRow) -> Unit,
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
            GoalCard(goal, txById, nowMs, stealth) { onEdit(goal) }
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
    Card(onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PlanTile(initialOf(bill.merchant))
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
                Text(
                    text = planMoney(bill.amountPaise, stealth),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onMarkPaid) { Text("Mark paid") }
                TextButton(onClick = onEdit) { Text("Edit") }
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
    onEdit: () -> Unit,
) {
    val view = remember(goal, txById, nowMs, stealth) { goalView(goal, txById, nowMs, stealth) }
    Card(onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PlanTile(initialOf(goal.name))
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
                Text(
                    text = planMoney(goal.targetPaise, stealth),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            PlanProgressBar(pct = view.pctFloored, warn = false)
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
    Card(onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PlanTile(initialOf(challenge.name))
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
                Text(
                    text = planMoney(challenge.dailyLimitPaise, stealth),
                    style = MaterialTheme.typography.titleMedium,
                )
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
}

@Composable
private fun BudgetCard(
    budget: BudgetRow,
    transactions: List<PlanTx>,
    nowMs: Long,
    stealth: Boolean,
    onEdit: () -> Unit,
) {
    val view = remember(budget, transactions, nowMs, stealth) {
        budgetView(budget, transactions, nowMs, stealth)
    }
    Card(onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PlanTile(initialOf(budget.category))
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
                Text(text = view.amountText, style = MaterialTheme.typography.titleMedium)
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
}

// ---- Small pieces ----

@Composable
private fun EmptyTab(title: String, message: String) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        ExpressiveEmptyState(title = title, message = message)
    }
}

@Composable
private fun SectionHeader(title: String, count: Int) {
    Text(
        text = "$title · $count",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun PlanTile(initial: String) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun PlanProgressBar(pct: Long, warn: Boolean) {
    LinearProgressIndicator(
        progress = { pct.coerceIn(0L, 100L) / 100f },
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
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
) {
    var merchant by remember(bill) { mutableStateOf(bill?.merchant ?: "") }
    var amount by remember(bill) { mutableStateOf(planRupeesText(bill?.amountPaise)) }
    var cadence by remember(bill) { mutableStateOf(bill?.cadence ?: BillCadence.MONTHLY) }
    var dueText by remember(bill) { mutableStateOf(dateKeyOfLocal(bill?.nextDueMs ?: nowMs)) }
    val amountPaise = parseRupeesToPaise(amount)
    val dueMs = parseDateKeyToMs(dueText)
    val valid = merchant.isNotBlank() && amountPaise != null && dueMs != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (bill == null) "Track a bill" else "Edit bill") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = merchant,
                    onValueChange = { merchant = it },
                    label = { Text("Merchant") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = sanitizePlanRupeeInput(it) },
                    label = { Text("Amount (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    isError = amount.isNotEmpty() && amountPaise == null,
                )
                Text("Repeats", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BillCadence.entries.forEach { option ->
                        FilterChip(
                            selected = cadence == option,
                            onClick = { cadence = option },
                            label = { Text(option.wire) },
                        )
                    }
                }
                OutlinedTextField(
                    value = dueText,
                    onValueChange = { dueText = it },
                    label = { Text("Next due (YYYY-MM-DD)") },
                    singleLine = true,
                    isError = dueText.isNotEmpty() && dueMs == null,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    val amt = amountPaise ?: return@TextButton
                    val due = dueMs ?: return@TextButton
                    val base = bill ?: TrackedBill(
                        id = planRowId("bill", nowMs),
                        merchant = "",
                        amountPaise = 0L,
                        cadence = BillCadence.MONTHLY,
                        nextDueMs = due,
                        paymentsMade = 0,
                        active = true,
                    )
                    onSave(
                        base.copy(
                            merchant = merchant.trim(),
                            amountPaise = amt,
                            cadence = cadence,
                            nextDueMs = due,
                            anchorMs = BillSchedule.reconciledAnchorMs(base, due, cadence),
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
                Text(planMoney(bill.amountPaise, stealth), style = MaterialTheme.typography.titleLarge)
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
