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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kharcha.data.LOAN_LENDER_MAX_LENGTH
import io.kharcha.data.LOAN_NAME_MAX_LENGTH
import io.kharcha.data.Loan
import io.kharcha.data.LoanStore
import io.kharcha.data.MAX_LOAN_TENURE_MONTHS
import io.kharcha.data.SettingsStore
import io.kharcha.data.nextLoanId
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaInitialTile
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaProgressBar
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.MoneyText
import kotlinx.coroutines.launch

/** Row mutations the Loans screen delegates to the store (built by [LoansRoute]). */
data class LoanActions(
    val save: (Loan) -> Unit,
    val delete: (String) -> Unit,
    val markPaid: (String) -> Unit,
    val undoPaid: (String) -> Unit,
    val setArchived: (String, Boolean) -> Unit,
)

/**
 * Loans & EMIs settings sub-screen: hosts [LoanStore] and wires the pure
 * transitions of [LoansState] into [LoansScreen]. Like exchange rates and
 * reimbursements it is shown in place from the Profile hub, so the Profile
 * screen owns back behavior and no shell route is needed.
 */
@Composable
fun LoansRoute(
    settingsStore: SettingsStore?,
    stealth: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    nowMs: Long = System.currentTimeMillis(),
) {
    val store = remember(settingsStore) { LoanStore(settingsStore) }
    val loans by remember(store) { store.loansFlow() }
        .collectAsStateWithLifecycle(initialValue = emptyList<Loan>())
    val scope = rememberCoroutineScope()
    val actions = LoanActions(
        save = { loan -> scope.launch { store.setAll(upsertLoan(loans, loan)) } },
        delete = { id -> scope.launch { store.setAll(deleteLoan(loans, id)) } },
        markPaid = { id -> scope.launch { store.setAll(markNextInstallmentPaid(loans, id)) } },
        undoPaid = { id -> scope.launch { store.setAll(undoLastInstallmentPaid(loans, id)) } },
        setArchived = { id, archived ->
            scope.launch { store.setAll(setLoanArchived(loans, id, archived)) }
        },
    )
    LoansScreen(
        loans = loans,
        stealth = stealth,
        actions = actions,
        onBack = onBack,
        modifier = modifier,
        nowMs = nowMs,
    )
}

private sealed interface LoanDialog {
    data class Edit(val loan: Loan?) : LoanDialog
    data class MarkPaid(val loan: Loan) : LoanDialog
}

@Composable
fun LoansScreen(
    loans: List<Loan>,
    stealth: Boolean,
    actions: LoanActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    nowMs: Long = System.currentTimeMillis(),
) {
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<LoanDialog?>(null) }
    val detail = detailId?.let { id -> loans.firstOrNull { it.id == id } }

    if (detail != null) {
        LoanDetailScreen(
            loan = detail,
            stealth = stealth,
            nowMs = nowMs,
            onBack = { detailId = null },
            onEdit = { dialog = LoanDialog.Edit(detail) },
            onDelete = {
                actions.delete(detail.id)
                detailId = null
            },
            onMarkPaid = { dialog = LoanDialog.MarkPaid(detail) },
            onUndoPaid = { actions.undoPaid(detail.id) },
            modifier = modifier,
        )
    } else {
        LoanListScreen(
            loans = loans,
            stealth = stealth,
            nowMs = nowMs,
            onBack = onBack,
            onOpen = { detailId = it.id },
            onAdd = { dialog = LoanDialog.Edit(null) },
            onMarkPaid = { dialog = LoanDialog.MarkPaid(it) },
            onToggleArchive = { loan -> actions.setArchived(loan.id, !loan.archived) },
            modifier = modifier,
        )
    }

    when (val current = dialog) {
        null -> Unit
        is LoanDialog.Edit -> LoanEditDialog(
            loan = current.loan,
            existing = loans,
            nowMs = nowMs,
            stealth = stealth,
            onDismiss = { dialog = null },
            onSave = { actions.save(it); dialog = null },
            onDelete = current.loan?.let { loan ->
                {
                    actions.delete(loan.id)
                    if (detailId == loan.id) detailId = null
                    dialog = null
                }
            },
        )
        is LoanDialog.MarkPaid -> LoanMarkPaidDialog(
            loan = current.loan,
            stealth = stealth,
            onDismiss = { dialog = null },
            onConfirm = { actions.markPaid(current.loan.id); dialog = null },
        )
    }
}

// ---- List ----

@Composable
private fun LoanListScreen(
    loans: List<Loan>,
    stealth: Boolean,
    nowMs: Long,
    onBack: () -> Unit,
    onOpen: (Loan) -> Unit,
    onAdd: () -> Unit,
    onMarkPaid: (Loan) -> Unit,
    onToggleArchive: (Loan) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ordered = remember(loans) { sortedLoans(loans) }
    val live = remember(ordered) { ordered.filter { !it.archived } }
    val monthlyEmi = remember(live) { live.sumOf { effectiveEmiPaise(it) } }
    val outstanding = remember(live) { live.sumOf { remainingBalancePaise(it) } }
    val paidOff = remember(live) { live.count { loanIsFullyPaid(it) } }
    val archivedCount = remember(ordered) { ordered.count { it.archived } }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text(text = "Back")
            }
            Text(
                text = "Loans & EMIs",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
            KharchaPill(
                text = "+",
                selected = true,
                onClick = onAdd,
                modifier = Modifier.semantics { contentDescription = "Add loan" },
            )
        }

        if (ordered.isEmpty()) {
            KharchaEmptyState(
                title = "No loans yet",
                subtitle = "Add a loan with its principal, rate and tenure to see the EMI, " +
                    "remaining balance and amortization table.",
                actionLabel = "Add loan",
                onAction = onAdd,
            )
            return@Column
        }

        KharchaSectionHeader(title = "Summary")
        KharchaCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SummaryFigure(label = "Monthly EMIs", modifier = Modifier.weight(1f)) {
                    MoneyText(paise = monthlyEmi, stealth = stealth)
                }
                SummaryFigure(label = "Outstanding", modifier = Modifier.weight(1f)) {
                    MoneyText(paise = outstanding, stealth = stealth)
                }
            }
            Text(
                text = "${live.size} active · $paidOff paid off" +
                    if (archivedCount > 0) " · $archivedCount archived" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        KharchaSectionHeader(title = "Your loans", count = ordered.size)
        ordered.forEach { loan ->
            LoanCard(
                loan = loan,
                stealth = stealth,
                nowMs = nowMs,
                onOpen = { onOpen(loan) },
                onMarkPaid = { onMarkPaid(loan) },
                onToggleArchive = { onToggleArchive(loan) },
            )
        }
    }
}

@Composable
private fun LoanCard(
    loan: Loan,
    stealth: Boolean,
    nowMs: Long,
    onOpen: () -> Unit,
    onMarkPaid: () -> Unit,
    onToggleArchive: () -> Unit,
) {
    val emi = remember(loan) { effectiveEmiPaise(loan) }
    val remaining = remember(loan) { remainingBalancePaise(loan) }
    val dueLabel = remember(loan, nowMs) { loanDueLabel(loan, nowMs) }
    val fullyPaid = remember(loan) { loanIsFullyPaid(loan) }
    val overdue = remember(loan, nowMs) {
        !loanIsFullyPaid(loan) &&
            dayDiffFromToday(loanNextDueMs(loan), startOfDayMs(nowMs)) < 0L
    }
    val totalEmis = remember(loan) { loanPayoffMonths(loan) }
    val paid = loan.paidMonths.coerceIn(0, totalEmis)

    KharchaCard(onClick = onOpen) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KharchaInitialTile(text = initialOf(loan.name))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = loan.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = (loan.lender ?: "Loan") + " · " +
                        "${loanRatePercentText(loan.annualRateBp)} p.a." +
                        if (loan.archived) " · archived" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                MoneyText(paise = emi, stealth = stealth, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "EMI",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        KharchaProgressBar(
            fraction = loanProgressFraction(loan),
            modifier = Modifier.padding(top = 12.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$paid of $totalEmis EMIs paid",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = dueLabel,
                style = MaterialTheme.typography.bodySmall,
                color = if (overdue) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Outstanding",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            MoneyText(paise = remaining, stealth = stealth, style = MaterialTheme.typography.bodySmall)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onToggleArchive) {
                Text(text = if (loan.archived) "Unarchive" else "Archive")
            }
            if (!fullyPaid) {
                TextButton(onClick = onMarkPaid) { Text(text = "Mark EMI paid") }
            }
        }
    }
}

// ---- Detail ----

@Composable
private fun LoanDetailScreen(
    loan: Loan,
    stealth: Boolean,
    nowMs: Long,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onMarkPaid: () -> Unit,
    onUndoPaid: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val schedule = remember(loan) { loanInstallments(loan) }
    val totals = remember(loan) { loanScheduleTotals(loan) }
    val emi = remember(loan) { effectiveEmiPaise(loan) }
    val remaining = remember(loan) { remainingBalancePaise(loan) }
    val dueLabel = remember(loan, nowMs) { loanDueLabel(loan, nowMs) }
    val fullyPaid = remember(loan) { loanIsFullyPaid(loan) }
    val totalEmis = remember(loan) { loanPayoffMonths(loan) }
    val paid = loan.paidMonths.coerceIn(0, totalEmis)
    val nextNumber = if (fullyPaid) null else paid + 1

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                    Text(text = "Back")
                }
                Text(
                    text = loan.name,
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = listOfNotNull(
                    loan.lender,
                    "${loanRatePercentText(loan.annualRateBp)} p.a.",
                    "${loan.tenureMonths} months",
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            KharchaCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SummaryFigure(label = "EMI", modifier = Modifier.weight(1f)) {
                        MoneyText(paise = emi, stealth = stealth, style = MaterialTheme.typography.titleLarge)
                    }
                    SummaryFigure(label = "Outstanding", modifier = Modifier.weight(1f)) {
                        MoneyText(paise = remaining, stealth = stealth, style = MaterialTheme.typography.titleLarge)
                    }
                }
                Text(
                    text = "$dueLabel · $paid of $totalEmis EMIs paid",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                KharchaProgressBar(
                    fraction = loanProgressFraction(loan),
                    modifier = Modifier.padding(top = 8.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (paid > 0) {
                        TextButton(onClick = onUndoPaid) { Text(text = "Undo payment") }
                    }
                    TextButton(onClick = onEdit) { Text(text = "Edit") }
                }
            }
        }

        item {
            KharchaSectionHeader(title = "Amortization", count = schedule.size)
        }
        items(schedule, key = { it.number }) { row ->
            InstallmentRow(
                loan = loan,
                installment = row,
                stealth = stealth,
                isNext = row.number == nextNumber,
                onMarkPaid = onMarkPaid,
            )
        }

        item {
            KharchaCard {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Total interest",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    MoneyText(paise = totals.interestPaise, stealth = stealth, style = MaterialTheme.typography.bodySmall)
                }
                Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Text(
                        text = "Total payments",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    MoneyText(paise = totals.paymentPaise, stealth = stealth, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(
                    onClick = onDelete,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = "Delete loan", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun InstallmentRow(
    loan: Loan,
    installment: LoanInstallment,
    stealth: Boolean,
    isNext: Boolean,
    onMarkPaid: () -> Unit,
) {
    val paid = installment.number <= loan.paidMonths
    val dueMs = remember(loan.startMs, installment.number) {
        loanInstallmentDueMs(loan, installment.number)
    }
    KharchaCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "#${installment.number}",
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = shortDateLabel(dueMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (paid) {
                Text(
                    text = "Paid",
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalKharchaExtraColors.current.income,
                )
            } else if (isNext) {
                Text(
                    text = "Next",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            MoneyText(
                paise = installment.paymentPaise,
                stealth = stealth,
                style = MaterialTheme.typography.titleSmall,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MetaMoney("Interest", installment.interestPaise, stealth, Modifier.weight(1f))
            MetaMoney("Principal", installment.principalPaise, stealth, Modifier.weight(1f))
            MetaMoney("Balance", installment.balancePaise, stealth, Modifier.weight(1f))
        }
        if (isNext) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onMarkPaid) { Text(text = "Mark paid") }
            }
        }
    }
}

@Composable
private fun MetaMoney(
    label: String,
    paise: Long,
    stealth: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        MoneyText(paise = paise, stealth = stealth, style = MaterialTheme.typography.bodySmall)
    }
}

// ---- Dialogs ----

@Composable
private fun LoanEditDialog(
    loan: Loan?,
    existing: List<Loan>,
    nowMs: Long,
    stealth: Boolean,
    onDismiss: () -> Unit,
    onSave: (Loan) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var form by remember(loan, nowMs) { mutableStateOf(seedLoanForm(loan, nowMs)) }
    val draft = remember(loan, form, nowMs, existing) {
        applyLoanForm(loan, form, nowMs, nextLoanId(existing, nowMs))
    }
    val principal = parseLoanPrincipalPaise(form.principalText)
    val rateBp = parseLoanRateBp(form.rateText)
    val tenure = parseLoanTenureMonths(form.tenureText)
    val startMs = parseDateKeyToMs(form.startDateText)
    val emiField = parseLoanEmiField(form.emiText)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = if (loan == null) "Add loan" else "Edit loan") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = form.name,
                    onValueChange = { form = form.copy(name = it) },
                    label = { Text(text = "Loan name") },
                    singleLine = true,
                    isError = form.name.trim().length > LOAN_NAME_MAX_LENGTH,
                    supportingText = if (form.name.trim().length > LOAN_NAME_MAX_LENGTH) {
                        { Text(text = "Keep the name under $LOAN_NAME_MAX_LENGTH characters") }
                    } else {
                        null
                    },
                )
                OutlinedTextField(
                    value = form.lender,
                    onValueChange = { form = form.copy(lender = it) },
                    label = { Text(text = "Lender (optional)") },
                    singleLine = true,
                    isError = form.lender.trim().length > LOAN_LENDER_MAX_LENGTH,
                )
                OutlinedTextField(
                    value = form.principalText,
                    onValueChange = { form = form.copy(principalText = sanitizePlanRupeeInput(it)) },
                    label = { Text(text = "Principal (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    isError = form.principalText.isNotEmpty() && principal == null,
                    supportingText = if (form.principalText.isNotEmpty() && principal == null) {
                        { Text(text = "Enter a valid amount above zero") }
                    } else {
                        null
                    },
                )
                OutlinedTextField(
                    value = form.rateText,
                    onValueChange = { form = form.copy(rateText = sanitizeLoanRateInput(it)) },
                    label = { Text(text = "Interest rate (% per year)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    isError = form.rateText.isNotEmpty() && rateBp == null,
                    supportingText = if (form.rateText.isNotEmpty() && rateBp == null) {
                        { Text(text = "Enter a rate between 0 and 1000%") }
                    } else {
                        { Text(text = "0 for an interest-free loan") }
                    },
                )
                OutlinedTextField(
                    value = form.tenureText,
                    onValueChange = { form = form.copy(tenureText = sanitizeLoanTenureInput(it)) },
                    label = { Text(text = "Tenure (months)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    isError = form.tenureText.isNotEmpty() && tenure == null,
                    supportingText = if (form.tenureText.isNotEmpty() && tenure == null) {
                        { Text(text = "Enter 1 to $MAX_LOAN_TENURE_MONTHS months") }
                    } else {
                        null
                    },
                )
                OutlinedTextField(
                    value = form.startDateText,
                    onValueChange = { form = form.copy(startDateText = it) },
                    label = { Text(text = "Start date (YYYY-MM-DD)") },
                    singleLine = true,
                    isError = form.startDateText.isNotEmpty() && startMs == null,
                    supportingText = if (form.startDateText.isNotEmpty() && startMs == null) {
                        { Text(text = "Enter the date as YYYY-MM-DD") }
                    } else {
                        { Text(text = "The first EMI is due one month later.") }
                    },
                )
                OutlinedTextField(
                    value = form.emiText,
                    onValueChange = { form = form.copy(emiText = sanitizePlanRupeeInput(it)) },
                    label = { Text(text = "EMI override (₹, optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    isError = !emiField.valid,
                    supportingText = if (!emiField.valid) {
                        { Text(text = "Enter a valid EMI, or leave blank") }
                    } else {
                        { Text(text = "Leave blank to use the calculated EMI") }
                    },
                )
                val preview = draft
                if (preview != null) {
                    HorizontalDivider()
                    val scheduleTotals = remember(preview) { loanScheduleTotals(preview) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SummaryFigure(label = "Monthly EMI", modifier = Modifier.weight(1f)) {
                            MoneyText(
                                paise = effectiveEmiPaise(preview),
                                stealth = stealth,
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        SummaryFigure(label = "Total interest", modifier = Modifier.weight(1f)) {
                            MoneyText(
                                paise = scheduleTotals.interestPaise,
                                stealth = stealth,
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                } else {
                    Text(
                        text = "Fill every required field with valid values.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = draft != null, onClick = { draft?.let(onSave) }) {
                Text(text = "Save")
            }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text(text = "Delete") }
                TextButton(onClick = onDismiss) { Text(text = "Cancel") }
            }
        },
    )
}

@Composable
private fun LoanMarkPaidDialog(
    loan: Loan,
    stealth: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val next = remember(loan) { nextInstallment(loan) }
    val dueMs = remember(loan, next) { next?.let { loanInstallmentDueMs(loan, it.number) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = "Mark EMI paid") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = loan.name, style = MaterialTheme.typography.titleMedium)
                if (next == null) {
                    Text(
                        text = "Every installment is already paid.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Text(
                        text = "Installment #${next.number}" +
                            (dueMs?.let { " · ${shortDateLabel(it)}" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    MoneyText(
                        paise = next.paymentPaise,
                        stealth = stealth,
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = "This records the payment against the loan only; " +
                            "it does not add a transaction to your ledger.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = next != null, onClick = onConfirm) { Text(text = "Confirm paid") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(text = "Cancel") }
        },
    )
}

// ---- Small shared pieces ----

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
