package io.kharcha.nativeapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kharcha.data.SettingsStore
import io.kharcha.logic.Money
import io.kharcha.logic.RuleActionType
import io.kharcha.logic.RuleConnector
import io.kharcha.logic.RuleEngine
import io.kharcha.logic.RuleField
import io.kharcha.logic.RuleValueKind
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import kotlinx.coroutines.launch

@Composable
fun RuleEditRoute(
    ruleId: String?,
    template: String?,
    settingsStore: SettingsStore?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(settingsStore, context) { RulesStore(settingsStore, context) }
    val loaded by remember(store) { store.rulesFlow() }
        .collectAsStateWithLifecycle(initialValue = null)
    var draft by remember { mutableStateOf<RuleDraft?>(null) }
    var seeded by remember(ruleId, template) { mutableStateOf(false) }

    LaunchedEffect(loaded, ruleId) {
        if (!seeded && loaded != null) {
            val existing = ruleId?.let { id -> loaded?.firstOrNull { it.id == id } }
            draft = when {
                existing != null -> draftFromRule(existing)
                ruleId == null -> starterDraft(template)
                else -> null
            }
            seeded = true
        }
    }

    val currentDraft = draft
    if (seeded && currentDraft == null) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            TextButton(onClick = onBack) { Text("Back") }
            Text("Rule not found.", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }
    if (currentDraft == null) return

    RuleEditScreen(
        draft = currentDraft,
        onDraftChange = { draft = it },
        onBack = onBack,
        onSave = {
            val d = draft
            if (d != null && d.system != true) {
                val current = loaded ?: emptyList()
                val now = System.currentTimeMillis()
                val id = d.id ?: newRuleId(
                    existingIds = current.map { it.id }.toSet(),
                    nowMs = now,
                    suffix = java.util.UUID.randomUUID().toString().take(6),
                )
                val normalized = d.copy(
                    id = id,
                    createdAtMs = if (d.id == null) now else d.createdAtMs,
                )
                val rule = validateDraftRule(normalized)
                if (rule != null) {
                    val next = if (d.id == null) current + rule else current.map { if (it.id == d.id) rule else it }
                    scope.launch {
                        store.persist(next)
                        onBack()
                    }
                }
            }
        },
    )
}

@Composable
fun RuleEditScreen(
    draft: RuleDraft,
    onDraftChange: (RuleDraft) -> Unit,
    onBack: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val errors = remember(draft) { validateDraft(draft) }
    val fieldErrors = remember(errors) { mapFieldErrors(errors) }
    val isSystem = draft.system == true
    val canSave = errors.isEmpty() && !isSystem
    var submitted by remember(draft.id) { mutableStateOf(false) }
    var nameTouched by remember(draft.id) { mutableStateOf(false) }
    var priorityTouched by remember(draft.id) { mutableStateOf(false) }
    var touchedConditions by remember(draft.id) { mutableStateOf(emptySet<Int>()) }
    var touchedActions by remember(draft.id) { mutableStateOf(emptySet<Int>()) }
    val handleSave: () -> Unit = {
        submitted = true
        if (canSave) onSave()
    }
    val visibleNameError = if (submitted || nameTouched) fieldErrors.name else null
    val visiblePriorityError = if (submitted || priorityTouched) fieldErrors.priority else null
    val visibleConditionsCountError = if (submitted || touchedConditions.isNotEmpty()) fieldErrors.conditionsCount else null
    val visibleActionsCountError = if (submitted || touchedActions.isNotEmpty()) fieldErrors.actionsCount else null
    val visibleSummary = if (submitted) fieldErrors.summary else emptyList()

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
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
                text = if (draft.id == null) "New rule" else "Edit rule",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
        }

        if (isSystem) {
            KharchaCard {
                Text(
                    text = "System rule. Use the switch on the rules list to enable or disable it.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        KharchaSectionHeader(title = "Basics")
        KharchaCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = {
                        nameTouched = true
                        onDraftChange(draft.copy(name = it))
                    },
                    label = { Text("Name") },
                    enabled = !isSystem,
                    isError = visibleNameError != null,
                    supportingText = visibleNameError?.let { message -> { Text(message) } },
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = draft.priorityText,
                    onValueChange = {
                        priorityTouched = true
                        onDraftChange(draft.copy(priorityText = it))
                    },
                    label = { Text("Priority") },
                    enabled = !isSystem,
                    isError = visiblePriorityError != null,
                    supportingText = visiblePriorityError?.let { message -> { Text(message) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sizeIn(minHeight = 48.dp)
                        .toggleable(
                            value = draft.enabled,
                            enabled = !isSystem,
                            role = Role.Switch,
                            onValueChange = { onDraftChange(draft.copy(enabled = it)) },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Enabled", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Switch(
                        checked = draft.enabled,
                        onCheckedChange = null,
                        enabled = !isSystem,
                    )
                }
            }
        }

        KharchaSectionHeader(title = "Conditions", count = draft.conditions.size)
        visibleConditionsCountError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        draft.conditions.forEachIndexed { index, condition ->
            KharchaCard {
                ConditionEditor(
                    index = index,
                    condition = condition,
                    error = if (submitted || index in touchedConditions) fieldErrors.conditionByIndex[index] else null,
                    enabled = !isSystem,
                    onChange = { next ->
                        touchedConditions = touchedConditions + index
                        onDraftChange(draft.updateCondition(index) { next })
                    },
                    onRemove = {
                        touchedConditions = touchedConditions
                            .filter { it != index }
                            .map { if (it > index) it - 1 else it }
                            .toSet()
                        onDraftChange(draft.removeCondition(index))
                    },
                )
            }
        }
        KharchaPill(
            text = "Add condition",
            onClick = { onDraftChange(draft.addCondition()) },
            enabled = !isSystem && draft.conditions.size < 10,
            modifier = Modifier.fillMaxWidth(),
        )

        KharchaSectionHeader(title = "Actions", count = draft.actions.size)
        visibleActionsCountError?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        draft.actions.forEachIndexed { index, action ->
            KharchaCard {
                ActionEditor(
                    index = index,
                    action = action,
                    error = if (submitted || index in touchedActions) fieldErrors.actionByIndex[index] else null,
                    enabled = !isSystem,
                    onChange = { next ->
                        touchedActions = touchedActions + index
                        onDraftChange(draft.updateAction(index) { next })
                    },
                    onRemove = {
                        touchedActions = touchedActions
                            .filter { it != index }
                            .map { if (it > index) it - 1 else it }
                            .toSet()
                        onDraftChange(draft.removeAction(index))
                    },
                )
            }
        }
        KharchaPill(
            text = "Add action",
            onClick = { onDraftChange(draft.addAction()) },
            enabled = !isSystem && draft.actions.size < 5,
            modifier = Modifier.fillMaxWidth(),
        )

        if (visibleSummary.isNotEmpty()) {
            Text(
                text = visibleSummary.take(5).joinToString("\n"),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        KharchaSectionHeader(title = "Preview")
        KharchaCard {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "If ${draftConditionsSummary(draft.conditions)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Then ${draftActionsSummary(draft.actions)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (submitted && errors.isNotEmpty()) {
                    Text(
                        text = "${errors.size} issue${if (errors.size == 1) "" else "s"} to fix before saving.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        if (!isSystem) {
            KharchaPill(
                text = "Save rule",
                selected = true,
                enabled = true,
                onClick = handleSave,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ConditionEditor(
    index: Int,
    condition: ConditionDraft,
    error: String?,
    enabled: Boolean,
    onChange: (ConditionDraft) -> Unit,
    onRemove: () -> Unit,
) {
    val spec = RuleEngine.FIELD_SPECS.getValue(condition.field)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Condition ${index + 1}",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRemove, enabled = enabled) {
                Text(
                    text = "Remove",
                    color = if (enabled) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    },
                )
            }
        }

        if (index > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Join", style = MaterialTheme.typography.bodySmall)
                RuleConnector.entries.forEach { connector ->
                    KharchaPill(
                        text = connector.wire,
                        selected = (condition.connector ?: RuleConnector.AND) == connector,
                        selectable = true,
                        enabled = enabled,
                        onClick = { onChange(condition.copy(connector = connector)) },
                    )
                }
            }
        }

        ChipRow {
            RuleField.entries.forEach { field ->
                KharchaPill(
                    text = fieldLabel(field),
                    selected = condition.field == field,
                    selectable = true,
                    enabled = enabled,
                    onClick = {
                        val fieldSpec = RuleEngine.FIELD_SPECS.getValue(field)
                        onChange(
                            ConditionDraft(
                                field = field,
                                op = fieldSpec.ops.first(),
                                connector = condition.connector,
                            ),
                        )
                    },
                )
            }
        }

        ChipRow {
            spec.ops.forEach { op ->
                KharchaPill(
                    text = opLabel(op),
                    selected = condition.op == op,
                    selectable = true,
                    enabled = enabled,
                    onClick = {
                        onChange(
                            condition.copy(
                                op = op,
                                secondValueText = if (op == "between") condition.secondValueText else "",
                            ),
                        )
                    },
                )
            }
        }

        when (spec.valueKind) {
            RuleValueKind.PAISE -> {
                var rupeeText by remember(index, condition.field) {
                    mutableStateOf(paiseTextToRupeeInput(condition.valueText))
                }
                LaunchedEffect(condition.valueText) {
                    val matches = rupeeText == condition.valueText ||
                        Money.parseRupeesToPaise(rupeeText)?.toString() == condition.valueText
                    if (!matches) rupeeText = paiseTextToRupeeInput(condition.valueText)
                }
                OutlinedTextField(
                    value = rupeeText,
                    onValueChange = { input ->
                        rupeeText = input
                        val stored = Money.parseRupeesToPaise(input)?.toString() ?: input
                        onChange(condition.copy(valueText = stored))
                    },
                    label = { Text(if (condition.op == "between") "Min (₹)" else "Amount (₹)") },
                    enabled = enabled,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (condition.op == "between") {
                    var maxRupeeText by remember(index, condition.field, condition.op) {
                        mutableStateOf(paiseTextToRupeeInput(condition.secondValueText))
                    }
                    LaunchedEffect(condition.secondValueText) {
                        val matches = maxRupeeText == condition.secondValueText ||
                            Money.parseRupeesToPaise(maxRupeeText)?.toString() == condition.secondValueText
                        if (!matches) maxRupeeText = paiseTextToRupeeInput(condition.secondValueText)
                    }
                    OutlinedTextField(
                        value = maxRupeeText,
                        onValueChange = { input ->
                            maxRupeeText = input
                            val stored = Money.parseRupeesToPaise(input)?.toString() ?: input
                            onChange(condition.copy(secondValueText = stored))
                        },
                        label = { Text("Max (₹)") },
                        enabled = enabled,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            RuleValueKind.BOOLEAN -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KharchaPill(
                        text = "Yes",
                        selected = condition.booleanValue,
                        selectable = true,
                        enabled = enabled,
                        onClick = { onChange(condition.copy(booleanValue = true)) },
                    )
                    KharchaPill(
                        text = "No",
                        selected = !condition.booleanValue,
                        selectable = true,
                        enabled = enabled,
                        onClick = { onChange(condition.copy(booleanValue = false)) },
                    )
                }
            }
            RuleValueKind.STRING -> {
                OutlinedTextField(
                    value = condition.valueText,
                    onValueChange = { onChange(condition.copy(valueText = it)) },
                    label = { Text("Value") },
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ActionEditor(
    index: Int,
    action: ActionDraft,
    error: String?,
    enabled: Boolean,
    onChange: (ActionDraft) -> Unit,
    onRemove: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Action ${index + 1}",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRemove, enabled = enabled) {
                Text(
                    text = "Remove",
                    color = if (enabled) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    },
                )
            }
        }

        ChipRow {
            RuleActionType.entries.forEach { type ->
                KharchaPill(
                    text = actionLabel(type),
                    selected = action.type == type,
                    selectable = true,
                    enabled = enabled,
                    onClick = {
                        onChange(
                            action.copy(
                                type = type,
                                valueText = if (type == RuleActionType.BLOCK_SAVE) "" else action.valueText,
                            ),
                        )
                    },
                )
            }
        }

        if (action.type != RuleActionType.BLOCK_SAVE) {
            OutlinedTextField(
                value = action.valueText,
                onValueChange = { onChange(action.copy(valueText = it)) },
                label = {
                    Text(if (action.type == RuleActionType.SET_CATEGORY) "Category" else "Merchant name")
                },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        content()
    }
}

private fun fieldLabel(field: RuleField): String = when (field) {
    RuleField.AMOUNT_PAISE -> "Amount"
    RuleField.IS_INCOME -> "Income"
    RuleField.MERCHANT -> "Merchant"
    RuleField.CATEGORY -> "Category"
    RuleField.BANK -> "Bank"
    RuleField.MASK -> "Account digits"
}

private fun opLabel(op: String): String = when (op) {
    "eq" -> "="
    "gt" -> ">"
    "gte" -> "≥"
    "lt" -> "<"
    "lte" -> "≤"
    "between" -> "between"
    "contains" -> "contains"
    "startsWith" -> "starts with"
    else -> op
}

private fun actionLabel(type: RuleActionType): String = when (type) {
    RuleActionType.SET_CATEGORY -> "Set category"
    RuleActionType.RENAME_MERCHANT -> "Rename merchant"
    RuleActionType.BLOCK_SAVE -> "Block save"
}

private fun paiseTextToRupeeInput(paiseText: String): String {
    val paise = paiseText.trim().toLongOrNull() ?: return paiseText
    val abs = kotlin.math.abs(paise)
    val rupees = abs / 100
    val rem = (abs % 100).toInt()
    val sign = if (paise < 0) "-" else ""
    return when {
        rem == 0 -> "$sign$rupees"
        rem % 10 == 0 -> "$sign$rupees.${rem / 10}"
        else -> "$sign$rupees.${rem.toString().padStart(2, '0')}"
    }
}

private fun formatPreviewAmount(paiseText: String): String {
    val paise = paiseText.trim().toLongOrNull()
    return if (paise != null) Money.formatPaise(paise) else paiseText.ifBlank { "…" }
}

private fun draftConditionsSummary(conditions: List<ConditionDraft>): String {
    if (conditions.isEmpty()) return "no conditions set"
    return conditions.mapIndexed { index, condition ->
        val spec = RuleEngine.FIELD_SPECS.getValue(condition.field)
        val value = when (spec.valueKind) {
            RuleValueKind.PAISE -> if (condition.op == "between") {
                "${formatPreviewAmount(condition.valueText)} and ${formatPreviewAmount(condition.secondValueText)}"
            } else {
                formatPreviewAmount(condition.valueText)
            }
            RuleValueKind.BOOLEAN -> if (condition.booleanValue) "Yes" else "No"
            RuleValueKind.STRING -> condition.valueText.ifBlank { "…" }
        }
        val part = "${fieldLabel(condition.field)} ${opLabel(condition.op)} $value"
        if (index == 0) part else "${(condition.connector ?: RuleConnector.AND).wire} $part"
    }.joinToString(" ")
}

private fun draftActionsSummary(actions: List<ActionDraft>): String {
    if (actions.isEmpty()) return "no actions set"
    return actions.joinToString(" · ") { action ->
        when (action.type) {
            RuleActionType.SET_CATEGORY ->
                if (action.valueText.isBlank()) "set category" else "set category to ${action.valueText.trim()}"
            RuleActionType.RENAME_MERCHANT ->
                if (action.valueText.isBlank()) "rename merchant" else "rename merchant to ${action.valueText.trim()}"
            RuleActionType.BLOCK_SAVE -> "block save"
        }
    }
}
