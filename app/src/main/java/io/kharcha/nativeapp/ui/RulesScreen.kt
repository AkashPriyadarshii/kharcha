package io.kharcha.nativeapp.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kharcha.data.SettingsStore
import io.kharcha.logic.Money
import io.kharcha.logic.RuleActionType
import io.kharcha.logic.RuleCondition
import io.kharcha.logic.RuleConnector
import io.kharcha.logic.RuleEngine
import io.kharcha.logic.RuleField
import io.kharcha.logic.RuleValueKind
import io.kharcha.logic.SmartRule
import io.kharcha.nativeapp.theme.LocalKharchaExtraColors
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaEmptyState
import io.kharcha.nativeapp.ui.design.KharchaInitialTile
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.pressScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val FIELD_LABELS: Map<RuleField, String> = mapOf(
    RuleField.AMOUNT_PAISE to "Amount",
    RuleField.IS_INCOME to "Income",
    RuleField.MERCHANT to "Merchant",
    RuleField.CATEGORY to "Category",
    RuleField.BANK to "Bank",
    RuleField.MASK to "Account digits",
)

private val OP_LABELS: Map<String, String> = mapOf(
    "eq" to "=",
    "gt" to ">",
    "gte" to "≥",
    "lt" to "<",
    "lte" to "≤",
    "between" to "between",
    "contains" to "contains",
    "startsWith" to "starts with",
)

private val STARTER_TEMPLATES: List<Pair<String, String>> = listOf(
    "merchant-category" to "Try: merchant contains → category",
    "large-amount" to "Try: amount over a value → category",
)

/** Delete-arm lifetime, matching the JS UndoToast window. */
private const val DELETE_ARM_TIMEOUT_MS = 4_000L

@Composable
fun RulesRoute(
    settingsStore: SettingsStore?,
    onOpenRule: (ruleId: String?, template: String?) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(settingsStore, context) { RulesStore(settingsStore, context) }
    val loaded by remember(store) { store.rulesFlow() }
        .collectAsStateWithLifecycle(initialValue = null)
    val rules = loaded ?: emptyList()
    val usage = remember(loaded) { store.usage() }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(confirmDeleteId) {
        if (confirmDeleteId != null) {
            delay(DELETE_ARM_TIMEOUT_MS)
            confirmDeleteId = null
        }
    }

    RulesScreen(
        rules = rules,
        usage = usage,
        confirmDeleteId = confirmDeleteId,
        onBack = onBack,
        onAdd = { onOpenRule(null, null) },
        onTemplate = { onOpenRule(null, it) },
        onOpen = { onOpenRule(it.id, null) },
        onToggle = { rule, enabled ->
            scope.launch {
                store.persist(rules.map { if (it.id == rule.id) it.copy(enabled = enabled) else it })
            }
        },
        onArmDelete = { id -> confirmDeleteId = if (confirmDeleteId == id) null else id },
        onDelete = { rule ->
            scope.launch { store.persist(rules.filterNot { it.id == rule.id }) }
            confirmDeleteId = null
        },
    )
}

@Composable
fun RulesScreen(
    rules: List<SmartRule>,
    usage: Map<String, Long>,
    confirmDeleteId: String?,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onTemplate: (String) -> Unit,
    onOpen: (SmartRule) -> Unit,
    onToggle: (SmartRule, Boolean) -> Unit,
    onArmDelete: (String) -> Unit,
    onDelete: (SmartRule) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sortedRules = remember(rules) { sortRulesForDisplay(rules) }
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onBack, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                Text("Back")
            }
            Text(
                text = "Smart rules",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
            KharchaPill(text = "New rule", selected = true, onClick = onAdd)
        }

        if (sortedRules.isEmpty()) {
            KharchaEmptyState(
                title = "No smart rules yet",
                subtitle = "Rules you create will automatically categorise, rename or block matching transactions.",
            )
            KharchaSectionHeader(title = "Start from a template:")
            KharchaCard {
                val extra = LocalKharchaExtraColors.current
                STARTER_TEMPLATES.forEachIndexed { index, (key, label) ->
                    if (index > 0) HorizontalDivider(color = extra.hairline)
                    RulesActionRow(label = label, onClick = { onTemplate(key) })
                }
            }
        } else {
            KharchaSectionHeader(title = "Your rules", count = sortedRules.size)
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(sortedRules, key = { it.id }) { rule ->
                    RuleCard(
                        rule = rule,
                        usageCount = usage[rule.id] ?: 0L,
                        armed = confirmDeleteId == rule.id,
                        onOpen = { onOpen(rule) },
                        onToggle = { enabled -> onToggle(rule, enabled) },
                        onArmDelete = { onArmDelete(rule.id) },
                        onDelete = { onDelete(rule) },
                    )
                }
            }
        }
    }
}

@Composable
private fun RulesActionRow(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .pressScale(interactionSource = interaction)
            .sizeIn(minHeight = 48.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun RuleCard(
    rule: SmartRule,
    usageCount: Long,
    armed: Boolean,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onArmDelete: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KharchaCard(modifier = modifier, onClick = onOpen) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            KharchaInitialTile(text = rule.name)
            Text(
                text = rule.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = rule.enabled,
                onCheckedChange = onToggle,
                modifier = Modifier
                    .sizeIn(minHeight = 48.dp, minWidth = 48.dp)
                    .semantics { contentDescription = "${rule.name} rule" },
            )
        }
        Text(
            text = "When ${conditionsSummary(rule)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        Text(
            text = "Then ${actionsSummary(rule)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            KharchaPill(text = if (rule.enabled) "On" else "Off", selected = rule.enabled)
            if (rule.system == true) {
                KharchaPill(text = "System")
            }
            Text(
                text = "Priority ${rule.priority} · ${usageLabel(usageCount)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
        if (RuleEngine.canDeleteRule(rule)) {
            TextButton(
                onClick = { if (armed) onDelete() else onArmDelete() },
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(
                    text = if (armed) "Tap again to delete" else "Delete",
                    color = if (armed) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

private fun usageLabel(usageCount: Long): String = when {
    usageCount <= 0L -> "Not used yet"
    usageCount == 1L -> "Used 1 time"
    else -> "Used ${formatIndianCount(usageCount)} times"
}

private fun formatIndianCount(value: Long): String {
    val digits = value.toString()
    if (digits.length <= 3) return digits
    val lastThree = digits.takeLast(3)
    val rest = digits.dropLast(3)
    val grouped = rest.reversed().chunked(2).joinToString(",").reversed()
    return "$grouped,$lastThree"
}

private fun conditionValueText(condition: RuleCondition): String {
    val spec = RuleEngine.FIELD_SPECS.getValue(condition.field)
    return when (spec.valueKind) {
        RuleValueKind.PAISE -> if (condition.op == "between") {
            val range = condition.value as? List<*>
            val lo = (range?.getOrNull(0) as? Number)?.toLong()
            val hi = (range?.getOrNull(1) as? Number)?.toLong()
            if (lo == null || hi == null) "—" else "${Money.formatPaise(lo)} and ${Money.formatPaise(hi)}"
        } else {
            (condition.value as? Number)?.toLong()?.let { Money.formatPaise(it) } ?: "—"
        }
        RuleValueKind.BOOLEAN -> (condition.value as? Boolean)?.let { if (it) "Yes" else "No" } ?: "—"
        RuleValueKind.STRING -> {
            val text = condition.value as? String ?: return "—"
            if (condition.field == RuleField.BANK && condition.op == "eq" && text.isEmpty()) {
                "(no bank)"
            } else {
                "\"$text\""
            }
        }
    }
}

private fun conditionsSummary(rule: SmartRule): String {
    if (rule.conditions.isEmpty()) return "No conditions set"
    return rule.conditions.mapIndexed { index, condition ->
        val part = "${FIELD_LABELS[condition.field] ?: condition.field.wire} " +
            "${OP_LABELS[condition.op] ?: condition.op} ${conditionValueText(condition)}"
        if (index == 0) part else "${if (condition.connector == RuleConnector.OR) "OR" else "AND"} $part"
    }.joinToString(" ")
}

private fun actionsSummary(rule: SmartRule): String {
    if (rule.actions.isEmpty()) return "No actions set"
    return rule.actions.joinToString(" · ") { action ->
        when (action.type) {
            RuleActionType.SET_CATEGORY ->
                if (action.value.isNullOrBlank()) "Set category" else "Set category to ${action.value}"
            RuleActionType.RENAME_MERCHANT ->
                if (action.value.isNullOrBlank()) "Rename merchant" else "Rename merchant to ${action.value}"
            RuleActionType.BLOCK_SAVE -> "Block save"
        }
    }
}
