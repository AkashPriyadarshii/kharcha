package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.kharcha.data.BudgetRow
import io.kharcha.logic.BudgetTrafficStatus
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaProgressBar
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.MoneyText

/**
 * Budget history drill-down: the last cycles of one budget as a list, each with
 * spent/effective limit, a traffic-coloured bar and the rollover carry that
 * flowed into it.
 *
 * The entry point is self-contained on purpose: navigation is the
 * orchestrator's job, so [onBack] is the only routing dependency and every
 * other input has a default. All amounts go through [MoneyText], so stealth
 * hides figures in one place. Math lives in [budgetCycleHistory].
 */
@Composable
fun BudgetHistoryScreen(
    budget: BudgetRow,
    transactions: List<PlanTx> = emptyList(),
    cycleDay: Long = budget.cycleStartDay,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier,
    nowMs: Long = System.currentTimeMillis(),
    stealth: Boolean = false,
    cycleCount: Int = DEFAULT_BUDGET_HISTORY_CYCLES,
) {
    val rows = remember(budget, transactions, cycleDay, nowMs, cycleCount) {
        budgetCycleHistory(budget, transactions, nowMs, cycleDay, cycleCount)
    }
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
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Column {
                    Text(
                        text = budget.category,
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(
                        text = "${budgetKindLabel(budget.kind)} budget · cycle starts on day $cycleDay",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item { KharchaSectionHeader(title = "Cycle history", count = rows.size) }
            if (rows.isEmpty()) {
                item {
                    KharchaEmptyState(
                        title = "No cycle history",
                        subtitle = "Past cycles appear here once this budget has a valid cycle window.",
                    )
                }
            }
            items(rows, key = { it.startMs }) { row ->
                BudgetCycleCard(row = row, stealth = stealth)
            }
        }
    }
}

@Composable
private fun BudgetCycleCard(row: BudgetCycleRow, stealth: Boolean) {
    val extra = LocalKharchaExtraColors.current
    val statusColor = when (row.status) {
        BudgetTrafficStatus.OVER -> extra.spendOver
        BudgetTrafficStatus.WARN -> extra.warn
        BudgetTrafficStatus.OK -> MaterialTheme.colorScheme.primary
    }
    val statusLabel = budgetCycleStatusLabel(row.status)
    KharchaCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = row.label, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = if (row.isCurrent) "Current cycle · $statusLabel" else statusLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (row.status == BudgetTrafficStatus.OK) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        statusColor
                    },
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                MoneyText(paise = row.spentPaise, stealth = stealth)
                Text(
                    text = " of ",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                MoneyText(
                    paise = row.limitPaise,
                    stealth = stealth,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        KharchaProgressBar(fraction = row.barPct / 100f, color = statusColor)
        val carry = row.carryPaise
        if (carry != null && carry != 0L) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                MoneyText(
                    paise = carry,
                    stealth = stealth,
                    showPlus = carry > 0L,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (carry > 0L) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        extra.spendOver
                    },
                )
                Text(
                    text = " carried into this cycle",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
