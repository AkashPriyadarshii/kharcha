package io.kharcha.nativeapp.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.kharcha.logic.PriceChange
import io.kharcha.logic.PriceChangeTxLike
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.MoneyText
import java.time.ZoneId

/**
 * Recurring commitments management screen: every detected series with its
 * merchant, cadence, average amount, next expected date and price change.
 * Active rows can be dismissed; dismissed rows live in a collapsed group and
 * can be restored. Opening a row hands the merchant to the ledger.
 *
 * Detection, dismissal keys and price-change flags come from
 * [buildRecurringGroups], which reuses the ported logic; this composable only
 * lays it out. [onOpenLedger] defaults to a no-op so the screen can be mounted
 * before navigation is wired.
 */
@Composable
fun RecurringScreen(
    subs: List<InsightsRecurring>,
    dismissedKeys: Set<String>,
    txs: List<PriceChangeTxLike> = emptyList(),
    nowMs: Long = System.currentTimeMillis(),
    stealth: Boolean = false,
    onBack: () -> Unit = {},
    onDismiss: (String) -> Unit = {},
    onRestore: (InsightsRecurring) -> Unit = {},
    onOpenLedger: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    zoneId: ZoneId = ZoneId.systemDefault(),
) {
    val groups = remember(subs, dismissedKeys, txs, nowMs, zoneId) {
        buildRecurringGroups(
            subs = subs,
            nowMs = nowMs,
            txs = txs,
            dismissedKeys = dismissedKeys,
            zoneId = zoneId,
        )
    }
    var dismissedExpanded by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text("Back")
            }
            Spacer(Modifier.weight(1f))
        }
        Text(text = "Recurring", style = MaterialTheme.typography.headlineMedium)
        Text(
            text = "Commitments detected from repeated charges.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        Row(
            modifier = Modifier.padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "${groups.active.size} active",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (groups.monthlyEquivalentPaise > 0L) {
                Text(
                    text = "·",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                MoneyText(
                    paise = groups.monthlyEquivalentPaise,
                    stealth = stealth,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "/mo",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        KharchaSectionHeader(title = "Active", count = groups.active.size)
        if (groups.active.isEmpty()) {
            KharchaEmptyState(
                title = "No recurring commitments",
                subtitle = "Repeated charges from the same merchant will appear here automatically.",
            )
        } else {
            groups.active.forEach { item ->
                RecurringSeriesRow(
                    item = item,
                    stealth = stealth,
                    actionLabel = "Dismiss",
                    onAction = { onDismiss(item.dismissKey) },
                    onOpenLedger = onOpenLedger,
                )
            }
        }

        if (groups.dismissed.isNotEmpty()) {
            KharchaSectionHeader(
                title = "Dismissed",
                count = groups.dismissed.size,
                trailing = {
                    TextButton(
                        onClick = { dismissedExpanded = !dismissedExpanded },
                        modifier = Modifier.sizeIn(minHeight = 48.dp),
                    ) {
                        Text(if (dismissedExpanded) "Hide" else "Show")
                    }
                },
            )
            if (dismissedExpanded) {
                groups.dismissed.forEach { item ->
                    RecurringSeriesRow(
                        item = item,
                        stealth = stealth,
                        actionLabel = "Restore",
                        onAction = { onRestore(item.source) },
                        onOpenLedger = onOpenLedger,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecurringSeriesRow(
    item: RecurringSeriesItem,
    stealth: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    onOpenLedger: (String) -> Unit,
) {
    KharchaCard(modifier = Modifier.padding(bottom = 10.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    role = Role.Button,
                    onClickLabel = "Search ledger for ${item.merchant}",
                ) { onOpenLedger(item.merchant) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.merchant,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${cadenceLabel(item.cadence)} · ${item.occurrences} charges",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = item.nextDueLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                item.priceChange?.let { change ->
                    PriceChangeLine(change = change, stealth = stealth)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                MoneyText(
                    paise = item.amountPaise,
                    stealth = stealth,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "avg",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onAction, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                    Text(actionLabel)
                }
            }
        }
    }
}

/**
 * Price-change warning with each amount rendered by [MoneyText], so stealth
 * masks both figures and the arrow stays readable.
 */
@Composable
private fun PriceChangeLine(change: PriceChange, stealth: Boolean) {
    val warn = LocalKharchaExtraColors.current.warn
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "Recent charges changed ",
            style = MaterialTheme.typography.bodySmall,
            color = warn,
            maxLines = 1,
        )
        MoneyText(
            paise = change.previousPaise,
            stealth = stealth,
            style = MaterialTheme.typography.bodySmall,
            color = warn,
        )
        Text(text = " → ", style = MaterialTheme.typography.bodySmall, color = warn, maxLines = 1)
        MoneyText(
            paise = change.latestPaise,
            stealth = stealth,
            style = MaterialTheme.typography.bodySmall,
            color = warn,
        )
    }
}
