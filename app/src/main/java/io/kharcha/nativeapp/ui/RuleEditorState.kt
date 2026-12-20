package io.kharcha.nativeapp.ui

import io.kharcha.logic.RuleAction
import io.kharcha.logic.RuleActionType
import io.kharcha.logic.RuleCondition
import io.kharcha.logic.RuleConnector
import io.kharcha.logic.RuleEngine
import io.kharcha.logic.RuleField
import io.kharcha.logic.RuleValueKind
import io.kharcha.logic.SmartRule
import io.kharcha.logic.ValidateRuleResult

/**
 * Pure draft/validation model for the rule editor (JS `rule-edit.tsx` parity).
 *
 * The UI keeps text for every value so a half-typed amount never crashes the
 * screen; [draftToSmartRule] parses those texts into the typed values
 * [RuleEngine.validateRule] expects, so validation stays the single source of
 * truth shared with the store and the capture engine.
 */

private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
private const val MIN_SAFE_INTEGER = -9_007_199_254_740_991L
private val INTEGER_TEXT = Regex("^-?\\d+$")

data class ConditionDraft(
    val field: RuleField = RuleField.MERCHANT,
    val op: String = "contains",
    val connector: RuleConnector? = null,
    val valueText: String = "",
    val secondValueText: String = "",
    val booleanValue: Boolean = false,
)

data class ActionDraft(
    val type: RuleActionType = RuleActionType.SET_CATEGORY,
    val valueText: String = "",
)

data class RuleDraft(
    /** Null while creating; existing rules keep their id. */
    val id: String? = null,
    val name: String = "",
    val priorityText: String = "100",
    val enabled: Boolean = true,
    val conditions: List<ConditionDraft> = listOf(ConditionDraft()),
    val actions: List<ActionDraft> = listOf(ActionDraft()),
    val system: Boolean? = null,
    val createdAtMs: Long = 0L,
)

data class RuleFieldErrors(
    val name: String? = null,
    val priority: String? = null,
    val conditionsCount: String? = null,
    val conditionByIndex: Map<Int, String> = emptyMap(),
    val actionsCount: String? = null,
    val actionByIndex: Map<Int, String> = emptyMap(),
    /** Errors with no field home, shown in the summary above Save. */
    val summary: List<String> = emptyList(),
)

/** JS `parsePriorityText`: whole text only, `Number.isSafeInteger` bounds. */
fun parsePriorityText(text: String): Long? {
    val trimmed = text.trim()
    if (!INTEGER_TEXT.matches(trimmed)) return null
    val value = trimmed.toLongOrNull() ?: return null
    return value.takeIf { it in MIN_SAFE_INTEGER..MAX_SAFE_INTEGER }
}

/** Parses an amount, or keeps the raw text so validation can explain it. */
private fun parseAmountOrRaw(text: String): Any {
    val trimmed = text.trim()
    if (!INTEGER_TEXT.matches(trimmed)) return trimmed
    return trimmed.toLongOrNull() ?: trimmed
}

fun ConditionDraft.toRuleCondition(): RuleCondition {
    val spec = RuleEngine.FIELD_SPECS.getValue(field)
    val value: Any? = when (spec.valueKind) {
        RuleValueKind.PAISE ->
            if (op == "between") {
                listOf(parseAmountOrRaw(valueText), parseAmountOrRaw(secondValueText))
            } else {
                parseAmountOrRaw(valueText)
            }
        RuleValueKind.BOOLEAN -> booleanValue
        RuleValueKind.STRING -> valueText
    }
    return RuleCondition(field, op, value, connector)
}

fun ActionDraft.toRuleAction(): RuleAction =
    if (type == RuleActionType.BLOCK_SAVE) RuleAction(type) else RuleAction(type, valueText)

fun draftToSmartRule(draft: RuleDraft, fallbackId: String = "new-rule-draft"): SmartRule =
    SmartRule(
        id = draft.id ?: fallbackId,
        name = draft.name,
        enabled = draft.enabled,
        priority = parsePriorityText(draft.priorityText) ?: 0L,
        system = draft.system,
        createdAtMs = draft.createdAtMs,
        conditions = draft.conditions.map { it.toRuleCondition() },
        actions = draft.actions.map { it.toRuleAction() },
    )

/**
 * RuleEngine errors plus a priority-text error. Priority text is a UI-only
 * concept (`Long` can never be an unsafe integer), so it is checked here and
 * the engine still validates every other field.
 */
fun validateDraft(draft: RuleDraft): List<String> {
    val errors = mutableListOf<String>()
    if (parsePriorityText(draft.priorityText) == null) errors.add("priority must be a safe integer")
    val result = RuleEngine.validateRule(draftToSmartRule(draft))
    if (result is ValidateRuleResult.Err) errors.addAll(result.errors)
    return errors
}

/** The normalized rule when the draft is valid, else null. */
fun validateDraftRule(draft: RuleDraft): SmartRule? {
    if (parsePriorityText(draft.priorityText) == null) return null
    return (RuleEngine.validateRule(draftToSmartRule(draft)) as? ValidateRuleResult.Ok)?.rule
}

/** Mirrors JS `nextRuleId`'s collision guard without its random source. */
fun newRuleId(existingIds: Set<String>, nowMs: Long, suffix: String): String {
    val base = "rule-$nowMs-$suffix"
    var id = base
    var guard = 0
    while (id in existingIds && guard < 10) {
        guard += 1
        id = "$base-$guard"
    }
    return id
}

fun mapFieldErrors(errors: List<String>): RuleFieldErrors {
    var name: String? = null
    var priority: String? = null
    var conditionsCount: String? = null
    var actionsCount: String? = null
    val conditionByIndex = linkedMapOf<Int, String>()
    val actionByIndex = linkedMapOf<Int, String>()
    val summary = mutableListOf<String>()

    val conditionRow = Regex("^conditions\\[(\\d+)]\\.?\\s*(.+)$")
    val actionRow = Regex("^actions\\[(\\d+)]\\.?\\s*(.+)$")

    for (error in errors) {
        when {
            error.startsWith("name ") -> if (name == null) {
                name = if (error.contains("non-empty")) "Give this rule a name." else "Name is too long."
            }
            error.startsWith("priority ") -> if (priority == null) {
                priority = "Enter a whole number for priority."
            }
            conditionRow.matches(error) -> {
                val match = conditionRow.find(error)!!
                val index = match.groupValues[1].toInt()
                if (!conditionByIndex.containsKey(index)) {
                    conditionByIndex[index] = conditionErrorText(match.groupValues[2], error)
                }
            }
            actionRow.matches(error) -> {
                val match = actionRow.find(error)!!
                val index = match.groupValues[1].toInt()
                if (!actionByIndex.containsKey(index)) {
                    actionByIndex[index] = actionErrorText(match.groupValues[2], error)
                }
            }
            error.startsWith("conditions must contain") ->
                if (conditionsCount == null) conditionsCount = "A rule needs between 1 and 10 conditions."
            error.startsWith("actions must contain") ->
                if (actionsCount == null) actionsCount = "A rule needs between 1 and 5 actions."
            else -> summary.add(error)
        }
    }
    return RuleFieldErrors(
        name = name,
        priority = priority,
        conditionsCount = conditionsCount,
        conditionByIndex = conditionByIndex,
        actionsCount = actionsCount,
        actionByIndex = actionByIndex,
        summary = summary,
    )
}

private fun conditionErrorText(rest: String, fallback: String): String = when {
    rest.startsWith("value must be a non-empty string") -> "Enter a value for this condition."
    rest.startsWith("value must be a string") -> "Enter a value for this condition."
    rest.startsWith("value must be a safe integer") -> "Enter a valid amount."
    rest.startsWith("value for between must be") -> "Enter both min and max amounts."
    rest.startsWith("value between min must be") -> "Min must be less than or equal to max."
    rest.startsWith("value must be a boolean") -> "Choose Yes or No."
    rest.contains("duplicates an earlier condition") -> "This duplicates an earlier condition."
    rest.startsWith("op ") -> "Choose a valid operator for this field."
    rest.startsWith("field is not a known") -> "Choose a field for this condition."
    rest.startsWith("connector must be") -> "Choose 'AND' or 'OR'."
    rest.startsWith("value must be at most") -> "Keep this value shorter."
    rest == "must be an object" -> "This condition is incomplete."
    else -> fallback
}

private fun actionErrorText(rest: String, fallback: String): String = when {
    rest.startsWith("value must be a non-empty string") -> "Enter a value for this action."
    rest.startsWith("value must be at most") -> "Keep this value shorter."
    rest.startsWith("value must be absent") -> "Block save doesn't take a value."
    rest.startsWith("type is not a known") -> "Choose a valid action."
    rest == "must be an object" -> "This action is incomplete."
    else -> fallback
}

// ---- Draft mutators (copy-on-write; the stored rule is never touched) ----

private fun normalizeConnectors(conditions: List<ConditionDraft>): List<ConditionDraft> =
    conditions.mapIndexed { index, condition ->
        if (index == 0) condition.copy(connector = null)
        else condition.copy(connector = condition.connector ?: RuleConnector.AND)
    }

fun RuleDraft.addCondition(): RuleDraft = copy(
    conditions = normalizeConnectors(
        conditions + ConditionDraft(connector = if (conditions.isEmpty()) null else RuleConnector.AND),
    ),
)

fun RuleDraft.removeCondition(index: Int): RuleDraft =
    copy(conditions = normalizeConnectors(conditions.filterIndexed { i, _ -> i != index }))

fun RuleDraft.updateCondition(index: Int, transform: (ConditionDraft) -> ConditionDraft): RuleDraft =
    copy(conditions = conditions.mapIndexed { i, condition -> if (i == index) transform(condition) else condition })

fun RuleDraft.setConditionField(index: Int, field: RuleField): RuleDraft = updateCondition(index) { condition ->
    val spec = RuleEngine.FIELD_SPECS.getValue(field)
    ConditionDraft(field = field, op = spec.ops.first(), connector = condition.connector)
}

fun RuleDraft.setConditionOp(index: Int, op: String): RuleDraft = updateCondition(index) { condition ->
    condition.copy(op = op, secondValueText = if (op == "between") condition.secondValueText else "")
}

fun RuleDraft.setConditionConnector(index: Int, connector: RuleConnector): RuleDraft =
    updateCondition(index) { if (index == 0) it else it.copy(connector = connector) }

fun RuleDraft.setConditionValue(index: Int, text: String): RuleDraft =
    updateCondition(index) { it.copy(valueText = text) }

fun RuleDraft.setConditionSecondValue(index: Int, text: String): RuleDraft =
    updateCondition(index) { it.copy(secondValueText = text) }

fun RuleDraft.setConditionBoolean(index: Int, value: Boolean): RuleDraft =
    updateCondition(index) { it.copy(booleanValue = value) }

fun RuleDraft.addAction(): RuleDraft = copy(actions = actions + ActionDraft())

fun RuleDraft.removeAction(index: Int): RuleDraft =
    copy(actions = actions.filterIndexed { i, _ -> i != index })

fun RuleDraft.updateAction(index: Int, transform: (ActionDraft) -> ActionDraft): RuleDraft =
    copy(actions = actions.mapIndexed { i, action -> if (i == index) transform(action) else action })

fun RuleDraft.setActionType(index: Int, type: RuleActionType): RuleDraft = updateAction(index) { action ->
    action.copy(type = type, valueText = if (type == RuleActionType.BLOCK_SAVE) "" else action.valueText)
}

fun RuleDraft.setActionValue(index: Int, text: String): RuleDraft =
    updateAction(index) { it.copy(valueText = text) }

// ---- Seeding ----

fun draftFromRule(rule: SmartRule): RuleDraft = RuleDraft(
    id = rule.id,
    name = rule.name,
    priorityText = rule.priority.toString(),
    enabled = rule.enabled,
    conditions = rule.conditions.map { condition ->
        val spec = RuleEngine.FIELD_SPECS.getValue(condition.field)
        ConditionDraft(
            field = condition.field,
            op = condition.op,
            connector = condition.connector,
            valueText = when {
                spec.valueKind == RuleValueKind.PAISE && condition.op == "between" ->
                    ((condition.value as? List<*>)?.getOrNull(0) ?: "").toString()
                spec.valueKind == RuleValueKind.BOOLEAN -> ""
                else -> condition.value?.toString() ?: ""
            },
            secondValueText = if (spec.valueKind == RuleValueKind.PAISE && condition.op == "between") {
                ((condition.value as? List<*>)?.getOrNull(1) ?: "").toString()
            } else {
                ""
            },
            booleanValue = condition.value as? Boolean ?: false,
        )
    },
    actions = rule.actions.map { action ->
        ActionDraft(type = action.type, valueText = action.value ?: "")
    },
    system = rule.system,
    createdAtMs = rule.createdAtMs,
)

/** Empty-state starter drafts (structure only; the user fills real values). */
fun starterDraft(templateKey: String?): RuleDraft = when (templateKey) {
    "merchant-category" -> RuleDraft(
        name = "Categorise by merchant",
        conditions = listOf(ConditionDraft(field = RuleField.MERCHANT, op = "contains")),
        actions = listOf(ActionDraft(type = RuleActionType.SET_CATEGORY)),
    )
    "large-amount" -> RuleDraft(
        name = "Large amounts",
        conditions = listOf(ConditionDraft(field = RuleField.AMOUNT_PAISE, op = "gt")),
        actions = listOf(ActionDraft(type = RuleActionType.SET_CATEGORY)),
    )
    else -> RuleDraft()
}

/** Engine display order: priority asc, newest first, id asc. */
fun sortRulesForDisplay(rules: List<SmartRule>): List<SmartRule> =
    rules.sortedWith(
        compareBy<SmartRule> { it.priority }
            .thenByDescending { it.createdAtMs }
            .thenBy { it.id },
    )
