package io.kharcha.nativeapp.ui

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.kharcha.data.SettingsStore
import io.kharcha.logic.RuleActionType
import io.kharcha.logic.RuleConnector
import io.kharcha.logic.RuleEngine
import io.kharcha.logic.RuleField
import io.kharcha.logic.RuleValueKind
import io.kharcha.nativeapp.ui.design.KharchaCard
import io.kharcha.nativeapp.ui.design.KharchaPill
import io.kharcha.nativeapp.ui.design.KharchaSectionHeader
import io.kharcha.nativeapp.ui.design.KharchaStatTile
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
            if (!isSystem) {
                TextButton(onClick = onSave, enabled = canSave, modifier = Modifier.sizeIn(minHeight = 48.dp)) {
                    Text("Save")
                }
            }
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
                    onValueChange = { onDraftChange(draft.copy(name = it)) },
                    label = { Text("Name") },
                    enabled = !isSystem,
                    isError = fieldErrors.name != null,
                    supportingText = fieldErrors.name?.let { message -> { Text(message) } },
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = draft.priorityText,
                    onValueChange = { onDraftChange(draft.copy(priorityText = it)) },
                    label = { Text("Priority") },
                    enabled = !isSystem,
                    isError = fieldErrors.priority != null,
                    supportingText = fieldErrors.priority?.let { message -> { Text(message) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Enabled", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Switch(
                        checked = draft.enabled,
                        onCheckedChange = { onDraftChange(draft.copy(enabled = it)) },
                        enabled = !isSystem,
                        modifier = Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp),
                    )
                }
            }
        }

        KharchaSectionHeader(title = "Conditions", count = draft.conditions.size)
        fieldErrors.conditionsCount?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        draft.conditions.forEachIndexed { index, condition ->
            KharchaCard {
                ConditionEditor(
                    index = index,
                    condition = condition,
                    error = fieldErrors.conditionByIndex[index],
                    enabled = !isSystem,
                    onChange = { next -> onDraftChange(draft.updateCondition(index) { next }) },
                    onRemove = { onDraftChange(draft.removeCondition(index)) },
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
        fieldErrors.actionsCount?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        draft.actions.forEachIndexed { index, action ->
            KharchaCard {
                ActionEditor(
                    index = index,
                    action = action,
                    error = fieldErrors.actionByIndex[index],
                    enabled = !isSystem,
                    onChange = { next -> onDraftChange(draft.updateAction(index) { next }) },
                    onRemove = { onDraftChange(draft.removeAction(index)) },
                )
            }
        }
        KharchaPill(
            text = "Add action",
            onClick = { onDraftChange(draft.addAction()) },
            enabled = !isSystem && draft.actions.size < 5,
            modifier = Modifier.fillMaxWidth(),
        )

        if (fieldErrors.summary.isNotEmpty()) {
            Text(
                text = fieldErrors.summary.take(5).joinToString("\n"),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        KharchaSectionHeader(title = "Preview")
        val previewColor = when {
            isSystem -> MaterialTheme.colorScheme.onSurfaceVariant
            canSave -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.error
        }
        KharchaStatTile(
            label = "Rule",
            value = "",
            accent = previewColor,
            footnote = if (errors.isEmpty()) {
                "${draft.conditions.size} condition${if (draft.conditions.size == 1) "" else "s"} · " +
                    "${draft.actions.size} action${if (draft.actions.size == 1) "" else "s"}"
            } else {
                "${errors.size} issue${if (errors.size == 1) "" else "s"} to fix before saving."
            },
            valueContent = {
                Text(
                    text = when {
                        isSystem -> "System rule"
                        canSave -> "Ready to save"
                        else -> "Not ready"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    color = previewColor,
                )
            },
        )

        if (!isSystem) {
            KharchaPill(
                text = "Save rule",
                selected = true,
                enabled = canSave,
                onClick = onSave,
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
            TextButton(onClick = onRemove, enabled = enabled) { Text("Remove") }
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
                OutlinedTextField(
                    value = condition.valueText,
                    onValueChange = { onChange(condition.copy(valueText = it)) },
                    label = { Text(if (condition.op == "between") "Min (paise)" else "Amount (paise)") },
                    enabled = enabled,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (condition.op == "between") {
                    OutlinedTextField(
                        value = condition.secondValueText,
                        onValueChange = { onChange(condition.copy(secondValueText = it)) },
                        label = { Text("Max (paise)") },
                        enabled = enabled,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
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
            TextButton(onClick = onRemove, enabled = enabled) { Text("Remove") }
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
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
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
