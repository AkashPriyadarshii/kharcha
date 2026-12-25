package io.kharcha.nativeapp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.kharcha.data.GoalRow
import io.kharcha.nativeapp.ui.design.KharchaBackHeader
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaInitialTile
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaProgressBar
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.MoneyText

/**
 * Goal detail: progress, contribution history and the goal's actions.
 *
 * Stateless apart from the delete confirmation. Every mutation is a callback so
 * [PlanScreen] keeps owning the store wiring: [onEdit] opens the existing goal
 * editor, [onAddContribution] opens the existing link sheet, [onDelete] removes
 * the goal and [onRemoveContribution] unlinks one transaction.
 */
@Composable
fun GoalDetailScreen(
    goal: GoalRow,
    txById: Map<String, PlanTx>,
    nowMs: Long,
    stealth: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: () -> Unit = {},
    onDelete: () -> Unit = {},
    onAddContribution: () -> Unit = {},
    onRemoveContribution: (String) -> Unit = {},
) {
    val summary = remember(goal, txById, nowMs) { goalDetailSummary(goal, txById, nowMs) }
    val history = remember(goal, txById, nowMs) { goalContributionHistory(goal, txById, nowMs) }
    val deadline = remember(goal.targetDateMs, nowMs) { goalDeadlineLabel(goal.targetDateMs, nowMs) }
    var confirmDelete by remember(goal.id) { mutableStateOf(false) }

    // Back gesture closes the detail before it leaves the Plan route.
    BackHandler(enabled = !confirmDelete, onBack = onBack)

    Column(modifier = modifier.fillMaxSize()) {
        KharchaBackHeader(
            title = "Goal",
            onBack = onBack,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            trailing = { KharchaPill(text = "Edit", onClick = onEdit) },
        )

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "goal-summary") {
                KharchaCard {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        KharchaInitialTile(text = initialOf(goal.name))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = goal.name,
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (goal.active) "Active goal" else "Inactive goal",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Saved",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            MoneyText(
                                paise = summary.savedPaise,
                                stealth = stealth,
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Target",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            MoneyText(
                                paise = summary.targetPaise,
                                stealth = stealth,
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                // Always "Left": the figure beneath is remainingPaise,
                                // which is ₹0 once funded ("Funded ₹0" read as a contradiction).
                                text = "Left",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            MoneyText(
                                paise = summary.remainingPaise,
                                stealth = stealth,
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                    KharchaProgressBar(
                        fraction = summary.pctFloored.coerceIn(0L, 100L) / 100f,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    Text(
                        text = "${summary.pctFloored}% of target · ${summary.contributionCount} " +
                            "contribution${if (summary.contributionCount == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    deadline?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }

            item(key = "goal-actions") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    KharchaPill(
                        text = "Add contribution",
                        selected = true,
                        enabled = goal.active,
                        onClick = onAddContribution,
                    )
                    OutlinedButton(
                        onClick = { confirmDelete = true },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Text("Delete goal", color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            item(key = "goal-contributions-header") {
                KharchaSectionHeader(title = "Contributions", count = history.size)
            }

            if (history.isEmpty()) {
                item(key = "goal-contributions-empty") {
                    KharchaEmptyState(
                        title = "No contributions yet",
                        subtitle = if (goal.active) {
                            "Add a transaction to start funding this goal."
                        } else {
                            "Reactivate the goal to add transactions."
                        },
                    )
                }
            } else {
                items(history, key = { it.txId }) { contribution ->
                    ContributionRow(
                        contribution = contribution,
                        nowMs = nowMs,
                        stealth = stealth,
                        onRemove = { onRemoveContribution(contribution.txId) },
                    )
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete goal?") },
            text = {
                Text(
                    "\"${goal.name}\" is removed. Linked transactions stay in your ledger " +
                        "and become unclaimed.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ContributionRow(
    contribution: GoalContribution,
    nowMs: Long,
    stealth: Boolean,
    onRemove: () -> Unit,
) {
    KharchaCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KharchaInitialTile(text = initialOf(contribution.label), size = 36.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = contribution.label,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${contribution.category} · " +
                        formatDateKey(dateKeyOfLocal(contribution.timestampMs), nowMs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!contribution.counted) {
                    Text(
                        text = "Pending · not counted yet",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            MoneyText(
                paise = contribution.amountPaise,
                stealth = stealth,
                style = MaterialTheme.typography.titleSmall,
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onRemove) {
                Text("Unlink", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
