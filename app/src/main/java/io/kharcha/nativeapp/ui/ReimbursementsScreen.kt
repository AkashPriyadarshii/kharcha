package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kharcha.data.Reimbursement
import io.kharcha.data.ReimbursementDirection
import io.kharcha.data.ReimbursementStore
import io.kharcha.data.SettingsStore
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaBackHeader
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.MoneyText
import kotlinx.coroutines.launch

/**
 * Reimbursements settings sub-screen: a local "who owes whom" ledger over
 * transactions. Hosted from the Profile hub in place (no nav route of its
 * own), like exchange rates, so the Profile screen owns back behavior.
 *
 * Every mutation goes through the pure transitions in
 * [ReimbursementsState] and is persisted as a whole sanitized list by
 * [ReimbursementStore]; the ledger never edits a transaction.
 */
@Composable
fun ReimbursementsRoute(
    settingsStore: SettingsStore?,
    stealth: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    nowMs: () -> Long = { System.currentTimeMillis() },
) {
    val store = remember(settingsStore) { ReimbursementStore(settingsStore) }
    val recordsFlow = remember(store) { store.reimbursementsFlow() }
    val records by recordsFlow.collectAsStateWithLifecycle(initialValue = emptyList<Reimbursement>())
    val scope = rememberCoroutineScope()

    ReimbursementsScreen(
        records = records,
        stealth = stealth,
        onBack = onBack,
        onSettle = { id ->
            scope.launch { store.setAll(settleReimbursement(records, id, nowMs())) }
        },
        onUndoSettle = { id ->
            scope.launch { store.setAll(undoSettleReimbursement(records, id)) }
        },
        onDelete = { id ->
            scope.launch { store.setAll(deleteReimbursement(records, id)) }
        },
        onAdd = { person, direction, amountPaise, note ->
            val next = addReimbursement(records, person, direction, amountPaise, nowMs(), note)
            val added = next != records
            if (added) scope.launch { store.setAll(next) }
            added
        },
        modifier = modifier,
    )
}

@Composable
fun ReimbursementsScreen(
    records: List<Reimbursement>,
    stealth: Boolean,
    onBack: () -> Unit,
    onSettle: (String) -> Unit,
    onUndoSettle: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAdd: (person: String, direction: ReimbursementDirection, amountPaise: Long, note: String) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val extra = LocalKharchaExtraColors.current
    val totals = remember(records) { reimbursementsTotals(records) }
    val balances = remember(records) { personBalances(records) }
    val openItems = remember(records) { openReimbursements(records) }
    val settledItems = remember(records) { settledReimbursements(records) }

    var person by rememberSaveable { mutableStateOf("") }
    var amountText by rememberSaveable { mutableStateOf("") }
    var direction by rememberSaveable { mutableStateOf(ReimbursementDirection.OWED_TO_ME) }
    var note by rememberSaveable { mutableStateOf("") }
    val amountPaise = remember(amountText) { parseReimbursementAmount(amountText) }
    val canAdd = person.isNotBlank() && amountPaise != null

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        KharchaBackHeader(
            title = "Reimbursements",
            onBack = onBack,
        )
        Text(
            text = "Track money you lent or borrowed outside the ledger. " +
                "Settling an entry clears it from the balance; the record stays for history.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        KharchaSectionHeader(title = "Summary")
        KharchaCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SummaryFigure(
                    label = "Owes you",
                    modifier = Modifier.weight(1f),
                ) {
                    MoneyText(paise = totals.owedToMePaise, stealth = stealth)
                }
                SummaryFigure(
                    label = "You owe",
                    modifier = Modifier.weight(1f),
                ) {
                    MoneyText(paise = totals.iOwePaise, stealth = stealth)
                }
                SummaryFigure(
                    label = "Net",
                    modifier = Modifier.weight(1f),
                ) {
                    MoneyText(
                        paise = totals.netPaise,
                        stealth = stealth,
                        showPlus = true,
                        color = if (totals.netPaise < 0L) MaterialTheme.colorScheme.error else Color.Unspecified,
                    )
                }
            }
            Text(
                text = "${totals.openCount} open · ${totals.settledCount} settled",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        KharchaSectionHeader(title = "Add entry")
        KharchaCard {
            OutlinedTextField(
                value = person,
                onValueChange = { person = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(text = "Person") },
                placeholder = { Text(text = "Who owes you, or who you owe") },
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReimbursementDirection.entries.forEach { option ->
                    KharchaPill(
                        text = reimbursementDirectionLabel(option),
                        selected = direction == option,
                        selectable = true,
                        onClick = { direction = option },
                    )
                }
            }
            OutlinedTextField(
                value = amountText,
                onValueChange = { amountText = it },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                singleLine = true,
                label = { Text(text = "Amount (₹)") },
                placeholder = { Text(text = "500") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                isError = amountText.isNotBlank() && amountPaise == null,
                supportingText = {
                    if (amountText.isNotBlank() && amountPaise == null) {
                        Text(text = "Enter a positive amount, like 500 or 1,250.50.")
                    }
                },
            )
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                singleLine = true,
                label = { Text(text = "Note (optional)") },
                placeholder = { Text(text = "Dinner split, cab share…") },
            )
            Button(
                onClick = {
                    val amount = amountPaise ?: return@Button
                    if (onAdd(person.trim(), direction, amount, note.trim())) {
                        person = ""
                        amountText = ""
                        note = ""
                    }
                },
                enabled = canAdd,
                modifier = Modifier.sizeIn(minHeight = 48.dp).padding(top = 8.dp),
            ) {
                Text(text = "Add")
            }
        }

        if (totals.isEmpty) {
            KharchaEmptyState(
                title = "No reimbursements yet",
                subtitle = "Add who owes you (or who you owe) above to start the ledger.",
            )
        }

        if (balances.isNotEmpty()) {
            KharchaSectionHeader(title = "People", count = balances.size)
            KharchaCard {
                balances.forEachIndexed { index, balance ->
                    if (index > 0) HorizontalDivider(color = extra.hairline)
                    Row(
                        modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = balance.person,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = personBalanceLabel(balance.netPaise),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        MoneyText(
                            paise = absPaise(balance.netPaise),
                            stealth = stealth,
                            color = when {
                                balance.netPaise > 0L -> extra.income
                                balance.netPaise < 0L -> extra.warn
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }

        if (openItems.isNotEmpty()) {
            KharchaSectionHeader(title = "Open", count = openItems.size)
            KharchaCard {
                openItems.forEachIndexed { index, record ->
                    if (index > 0) HorizontalDivider(color = extra.hairline)
                    ReimbursementRow(
                        record = record,
                        stealth = stealth,
                        actionLabel = "Settle",
                        onAction = { onSettle(record.id) },
                        onDelete = { onDelete(record.id) },
                    )
                }
            }
        }

        if (settledItems.isNotEmpty()) {
            KharchaSectionHeader(title = "Settled", count = settledItems.size)
            KharchaCard {
                settledItems.forEachIndexed { index, record ->
                    if (index > 0) HorizontalDivider(color = extra.hairline)
                    ReimbursementRow(
                        record = record,
                        stealth = stealth,
                        actionLabel = "Undo",
                        onAction = { onUndoSettle(record.id) },
                        onDelete = { onDelete(record.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryFigure(
    label: String,
    modifier: Modifier = Modifier,
    value: @Composable () -> Unit,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        value()
    }
}

@Composable
private fun ReimbursementRow(
    record: Reimbursement,
    stealth: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = record.person,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = reimbursementDirectionLabel(record.direction) +
                        if (record.settled) " · settled" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (record.note.isNotBlank()) {
                    Text(
                        text = record.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            MoneyText(paise = signedReimbursementPaise(record), stealth = stealth, showPlus = true)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onAction, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text(text = actionLabel)
            }
            TextButton(onClick = onDelete, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text(text = "Delete")
            }
        }
    }
}

private fun absPaise(value: Long): Long = if (value < 0L) -value else value
