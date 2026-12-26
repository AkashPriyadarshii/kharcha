package io.kharcha.logic

import java.util.Locale

enum class RuleField(val wire: String) {
    AMOUNT_PAISE("amountPaise"),
    IS_INCOME("isIncome"),
    MERCHANT("merchant"),
    CATEGORY("category"),
    BANK("bank"),
    MASK("mask"),
    ;

    companion object {
        fun fromWire(value: String?): RuleField? = entries.firstOrNull { it.wire == value }
    }
}

enum class RuleConnector(val wire: String) {
    AND("AND"),
    OR("OR"),
    ;

    companion object {
        fun fromWire(value: String?): RuleConnector? = entries.firstOrNull { it.wire == value }
    }
}

enum class RuleActionType(val wire: String) {
    SET_CATEGORY("setCategory"),
    RENAME_MERCHANT("renameMerchant"),
    BLOCK_SAVE("blockSave"),
    ;

    companion object {
        fun fromWire(value: String?): RuleActionType? = entries.firstOrNull { it.wire == value }
    }
}

enum class RuleValueKind {
    PAISE,
    BOOLEAN,
    STRING,
}

data class RuleFieldSpec(
    val ops: List<String>,
    val valueKind: RuleValueKind,
)

data class RuleCondition(
    val field: RuleField,
    val op: String,
    val value: Any?,
    val connector: RuleConnector? = null,
)

data class RuleAction(
    val type: RuleActionType,
    val value: String? = null,
)

data class SmartRule(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val priority: Long,
    val system: Boolean? = null,
    val createdAtMs: Long,
    val conditions: List<RuleCondition>,
    val actions: List<RuleAction>,
)

data class RuleTxLike(
    val amountPaise: Long,
    val isIncome: Boolean,
    val merchant: String,
    val category: String,
    val bank: String? = null,
    val mask: String? = null,
)

sealed interface ValidateRuleResult {
    data class Ok(val rule: SmartRule) : ValidateRuleResult
    data class Err(val errors: List<String>) : ValidateRuleResult
}

data class ApplyRulesResult(
    val matchedRuleId: String?,
    val blocked: Boolean,
    val category: String?,
    val merchant: String?,
)

object RuleEngine {
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    private const val MIN_SAFE_INTEGER = -9_007_199_254_740_991L
    private const val MAX_NAME = 60
    private const val MAX_STRING_VALUE = 120
    private const val MAX_ACTION_VALUE = 60
    private const val MAX_CONDITIONS = 10
    private const val MAX_ACTIONS = 5
    private const val MAX_ERRORS = 20

    /**
     * 2^53 as a Double. The largest safe integer (2^53 - 1) is odd and rounds
     * UP to this value as a Double, so the safe check must be a strict `<`.
     */
    private const val TWO_POW_53 = 9_007_199_254_740_992.0

    val FIELD_SPECS: Map<RuleField, RuleFieldSpec> = mapOf(
        RuleField.AMOUNT_PAISE to RuleFieldSpec(listOf("eq", "gt", "gte", "lt", "lte", "between"), RuleValueKind.PAISE),
        RuleField.IS_INCOME to RuleFieldSpec(listOf("eq"), RuleValueKind.BOOLEAN),
        RuleField.MERCHANT to RuleFieldSpec(listOf("contains", "eq", "startsWith"), RuleValueKind.STRING),
        RuleField.CATEGORY to RuleFieldSpec(listOf("eq", "contains"), RuleValueKind.STRING),
        RuleField.BANK to RuleFieldSpec(listOf("eq", "contains"), RuleValueKind.STRING),
        RuleField.MASK to RuleFieldSpec(listOf("eq", "contains"), RuleValueKind.STRING),
    )

    private val RULE_KEYS = setOf(
        "id", "name", "enabled", "priority", "system", "createdAtMs", "conditions", "actions",
    )
    private val CONDITION_KEYS = setOf("field", "op", "value", "connector")
    private val ACTION_KEYS = setOf("type", "value")

    fun normalizeRuleText(value: String): String =
        JsCompat.trimJs(value).lowercase(Locale.ROOT)

    private fun toSafeLong(v: Any?): Long? = when (v) {
        is Long -> if (v in MIN_SAFE_INTEGER..MAX_SAFE_INTEGER) v else null
        is Int -> v.toLong()
        is Short -> v.toLong()
        is Byte -> v.toLong()
        // JS has a single number type, so Number.isSafeInteger(1.0) is true.
        // RuleJson already folds integral JSON numbers to Long, so this only
        // widens the untyped API for callers holding a Double directly.
        is Double -> if (v.isFinite() && v == Math.floor(v) && Math.abs(v) < TWO_POW_53) v.toLong() else null
        else -> null
    }

    private fun isPaiseValue(v: Any?): Boolean {
        val n = toSafeLong(v) ?: return false
        return n >= 0L
    }

    private fun jsonStringifyString(s: String): String {
        val sb = StringBuilder()
        sb.append('"')
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\b' -> sb.append("\\b")
                c == '\u000C' -> sb.append("\\f")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u%04x".format(Locale.ROOT, c.code))
                c.isHighSurrogate() -> {
                    val next = if (i + 1 < s.length) s[i + 1] else null
                    if (next != null && next.isLowSurrogate()) {
                        sb.append(c).append(next)
                        i += 1
                    } else {
                        sb.append("\\u%04x".format(Locale.ROOT, c.code))
                    }
                }
                c.isLowSurrogate() -> sb.append("\\u%04x".format(Locale.ROOT, c.code))
                else -> sb.append(c)
            }
            i += 1
        }
        sb.append('"')
        return sb.toString()
    }

    private fun jsonStringify(v: Any?): String = when (v) {
        null -> "null"
        is String -> jsonStringifyString(v)
        is Boolean, is Number -> v.toString()
        is List<*> -> v.joinToString(",", "[", "]") { jsonStringify(it) }
        else -> jsonStringifyString(v.toString())
    }

    fun validateRule(rule: SmartRule): ValidateRuleResult {
        val map = linkedMapOf<String, Any?>(
            "id" to rule.id,
            "name" to rule.name,
            "enabled" to rule.enabled,
            "priority" to rule.priority,
            "createdAtMs" to rule.createdAtMs,
            "conditions" to rule.conditions.map { c ->
                linkedMapOf<String, Any?>(
                    "field" to c.field.wire,
                    "op" to c.op,
                    "value" to c.value,
                ).apply {
                    if (c.connector != null) put("connector", c.connector.wire)
                }
            },
            "actions" to rule.actions.map { a ->
                linkedMapOf<String, Any?>(
                    "type" to a.type.wire,
                ).apply {
                    if (a.value != null) put("value", a.value)
                }
            },
        )
        if (rule.system != null) map["system"] = rule.system
        return validateRule(map)
    }

    fun validateRule(input: Any?): ValidateRuleResult {
        val errors = mutableListOf<String>()
        fun fail(msg: String) {
            errors.add(msg)
        }

        if (input is SmartRule) return validateRule(input)
        if (input !is Map<*, *>) {
            return ValidateRuleResult.Err(listOf("rule must be an object"))
        }

        for (key in input.keys) {
            if (key !is String || key !in RULE_KEYS) {
                fail("unknown rule field: $key")
            }
        }

        var id = ""
        val rawId = input["id"]
        if (rawId !is String || JsCompat.trimJs(rawId).isEmpty()) {
            fail("id must be a non-empty string")
        } else {
            id = JsCompat.trimJs(rawId)
        }

        var name = ""
        val rawName = input["name"]
        if (rawName !is String || JsCompat.trimJs(rawName).isEmpty()) {
            fail("name must be a non-empty string")
        } else if (JsCompat.trimJs(rawName).length > MAX_NAME) {
            fail("name must be at most $MAX_NAME characters")
        } else {
            name = JsCompat.trimJs(rawName)
        }

        var enabled = false
        val rawEnabled = input["enabled"]
        if (rawEnabled !is Boolean) {
            fail("enabled must be a boolean")
        } else {
            enabled = rawEnabled
        }

        var priority = 0L
        val rawPriority = toSafeLong(input["priority"])
        if (rawPriority == null) {
            fail("priority must be a safe integer")
        } else {
            priority = rawPriority
        }

        var system: Boolean? = null
        if (input.containsKey("system")) {
            val rawSystem = input["system"]
            if (rawSystem !is Boolean) {
                fail("system must be a boolean when present")
            } else {
                system = rawSystem
            }
        }

        var createdAtMs = 0L
        val rawCreatedAt = toSafeLong(input["createdAtMs"])
        if (rawCreatedAt == null || rawCreatedAt < 0L) {
            fail("createdAtMs must be a safe integer >= 0")
        } else {
            createdAtMs = rawCreatedAt
        }

        val conditions = mutableListOf<RuleCondition>()
        val rawConditions = input["conditions"]
        if (rawConditions !is List<*>) {
            fail("conditions must be an array")
        } else {
            if (rawConditions.isEmpty() || rawConditions.size > MAX_CONDITIONS) {
                fail("conditions must contain 1..$MAX_CONDITIONS entries")
            }
            val seen = mutableSetOf<String>()
            rawConditions.forEachIndexed { i, raw ->
                val at = "conditions[$i]"
                if (raw !is Map<*, *>) {
                    fail("$at must be an object")
                    return@forEachIndexed
                }
                for (key in raw.keys) {
                    if (key !is String || key !in CONDITION_KEYS) {
                        fail("$at unknown field: $key")
                    }
                }
                val rawField = raw["field"]
                val field = if (rawField is String) RuleField.fromWire(rawField) else null
                if (field == null) {
                    fail("$at.field is not a known rule field")
                    return@forEachIndexed
                }
                val spec = FIELD_SPECS.getValue(field)
                val op = raw["op"]
                if (op !is String || op !in spec.ops) {
                    // JS interpolates String(op): an absent key is 'undefined',
                    // an explicit null is 'null'. Kotlin collapses both to null.
                    val shown = if (raw.containsKey("op")) JsCompat.jsStringValue(op) else "undefined"
                    fail("$at.op '$shown' is not valid for field '${field.wire}'")
                    return@forEachIndexed
                }
                var connector: RuleConnector? = null
                if (raw.containsKey("connector")) {
                    val rawConn = raw["connector"]
                    val parsedConn = if (rawConn is String) RuleConnector.fromWire(rawConn) else null
                    if (parsedConn == null) {
                        fail("$at.connector must be 'AND' or 'OR'")
                        return@forEachIndexed
                    }
                    connector = parsedConn
                }
                val value = raw["value"]
                val normalizedValue: Any?
                when (spec.valueKind) {
                    RuleValueKind.PAISE -> {
                        if (op == "between") {
                            if (value !is List<*> || value.size != 2 || !isPaiseValue(value[0]) || !isPaiseValue(value[1])) {
                                fail("$at.value for between must be [min, max] safe integers >= 0")
                                return@forEachIndexed
                            }
                            val min = toSafeLong(value[0])!!
                            val max = toSafeLong(value[1])!!
                            if (min > max) {
                                fail("$at.value between min must be <= max (would never fire)")
                                return@forEachIndexed
                            }
                            normalizedValue = listOf(min, max)
                        } else {
                            if (!isPaiseValue(value)) {
                                fail("$at.value must be a safe integer >= 0")
                                return@forEachIndexed
                            }
                            normalizedValue = toSafeLong(value)!!
                        }
                    }
                    RuleValueKind.BOOLEAN -> {
                        if (value !is Boolean) {
                            fail("$at.value must be a boolean")
                            return@forEachIndexed
                        }
                        normalizedValue = value
                    }
                    RuleValueKind.STRING -> {
                        val allowEmpty = field == RuleField.BANK && op == "eq"
                        if (value !is String) {
                            fail("$at.value must be a string")
                            return@forEachIndexed
                        }
                        val trimmed = JsCompat.trimJs(value)
                        if (!allowEmpty && trimmed.isEmpty()) {
                            fail("$at.value must be a non-empty string")
                            return@forEachIndexed
                        }
                        if (trimmed.length > MAX_STRING_VALUE) {
                            fail("$at.value must be at most $MAX_STRING_VALUE characters")
                            return@forEachIndexed
                        }
                        normalizedValue = trimmed
                    }
                }
                val effectiveConnector = if (i == 0) null else connector
                val dupKey = "${field.wire}|$op|${jsonStringify(normalizedValue)}|${effectiveConnector?.wire ?: "AND"}"
                if (!seen.add(dupKey)) {
                    fail("$at duplicates an earlier condition")
                    return@forEachIndexed
                }
                conditions.add(RuleCondition(field, op, normalizedValue, effectiveConnector))
            }
        }

        val actions = mutableListOf<RuleAction>()
        val rawActions = input["actions"]
        if (rawActions !is List<*>) {
            fail("actions must be an array")
        } else {
            if (rawActions.isEmpty() || rawActions.size > MAX_ACTIONS) {
                fail("actions must contain 1..$MAX_ACTIONS entries")
            }
            rawActions.forEachIndexed { i, raw ->
                val at = "actions[$i]"
                if (raw !is Map<*, *>) {
                    fail("$at must be an object")
                    return@forEachIndexed
                }
                for (key in raw.keys) {
                    if (key !is String || key !in ACTION_KEYS) {
                        fail("$at unknown field: $key")
                    }
                }
                val rawType = raw["type"]
                val type = if (rawType is String) RuleActionType.fromWire(rawType) else null
                if (type == null) {
                    fail("$at.type is not a known rule action")
                    return@forEachIndexed
                }
                if (type == RuleActionType.BLOCK_SAVE) {
                    if (raw.containsKey("value")) {
                        fail("$at.value must be absent for blockSave")
                        return@forEachIndexed
                    }
                    actions.add(RuleAction(RuleActionType.BLOCK_SAVE))
                    return@forEachIndexed
                }
                val rawValue = raw["value"]
                if (rawValue !is String || JsCompat.trimJs(rawValue).isEmpty()) {
                    fail("$at.value must be a non-empty string")
                    return@forEachIndexed
                }
                if (JsCompat.trimJs(rawValue).length > MAX_ACTION_VALUE) {
                    fail("$at.value must be at most $MAX_ACTION_VALUE characters")
                    return@forEachIndexed
                }
                actions.add(RuleAction(type, JsCompat.trimJs(rawValue)))
            }
        }

        if (errors.isNotEmpty()) {
            return ValidateRuleResult.Err(errors.take(MAX_ERRORS))
        }

        return ValidateRuleResult.Ok(
            SmartRule(
                id = id,
                name = name,
                enabled = enabled,
                priority = priority,
                system = system,
                createdAtMs = createdAtMs,
                conditions = conditions,
                actions = actions,
            ),
        )
    }

    private fun evalStringOp(op: String, haystack: String, rawNeedle: String): Boolean {
        val needle = normalizeRuleText(rawNeedle)
        return when (op) {
            "eq" -> haystack == needle
            "contains" -> haystack.contains(needle)
            "startsWith" -> haystack.startsWith(needle)
            else -> false
        }
    }

    private fun evalCondition(cond: RuleCondition, tx: RuleTxLike): Boolean = when (cond.field) {
        RuleField.AMOUNT_PAISE -> {
            val amount = tx.amountPaise
            when (cond.op) {
                "eq" -> amount == toSafeLong(cond.value)
                "gt" -> toSafeLong(cond.value)?.let { amount > it } ?: false
                "gte" -> toSafeLong(cond.value)?.let { amount >= it } ?: false
                "lt" -> toSafeLong(cond.value)?.let { amount < it } ?: false
                "lte" -> toSafeLong(cond.value)?.let { amount <= it } ?: false
                "between" -> {
                    val range = cond.value as? List<*>
                    val min = range?.getOrNull(0)?.let { toSafeLong(it) }
                    val max = range?.getOrNull(1)?.let { toSafeLong(it) }
                    if (min != null && max != null) amount in min..max else false
                }
                else -> false
            }
        }
        RuleField.IS_INCOME -> tx.isIncome == (cond.value as? Boolean)
        RuleField.MERCHANT -> evalStringOp(cond.op, normalizeRuleText(tx.merchant), cond.value as? String ?: "")
        RuleField.CATEGORY -> evalStringOp(cond.op, normalizeRuleText(tx.category), cond.value as? String ?: "")
        RuleField.BANK -> evalStringOp(cond.op, normalizeRuleText(tx.bank ?: ""), cond.value as? String ?: "")
        RuleField.MASK -> evalStringOp(cond.op, normalizeRuleText(tx.mask ?: ""), cond.value as? String ?: "")
    }

    private fun ruleMatches(rule: SmartRule, tx: RuleTxLike): Boolean {
        var result = false
        rule.conditions.forEachIndexed { i, cond ->
            val c = evalCondition(cond, tx)
            result = if (i == 0) {
                c
            } else {
                if (cond.connector == RuleConnector.OR) result || c else result && c
            }
        }
        return result
    }

    fun applyRules(rules: List<SmartRule>, tx: RuleTxLike): ApplyRulesResult {
        val none = ApplyRulesResult(null, false, null, null)
        val candidates = mutableListOf<SmartRule>()
        for (raw in rules) {
            val res = validateRule(raw)
            if (res is ValidateRuleResult.Ok && res.rule.enabled) {
                candidates.add(res.rule)
            }
        }
        candidates.sortWith(
            compareBy<SmartRule> { it.priority }
                .thenByDescending { it.createdAtMs }
                .thenBy { it.id },
        )

        for (candidate in candidates) {
            if (!ruleMatches(candidate, tx)) continue
            if (candidate.actions.any { it.type == RuleActionType.BLOCK_SAVE }) {
                return ApplyRulesResult(candidate.id, true, null, null)
            }
            var category: String? = null
            var merchant: String? = null
            for (action in candidate.actions) {
                when (action.type) {
                    RuleActionType.SET_CATEGORY -> category = action.value
                    RuleActionType.RENAME_MERCHANT -> merchant = action.value
                    RuleActionType.BLOCK_SAVE -> Unit
                }
            }
            return ApplyRulesResult(candidate.id, false, category, merchant)
        }
        return none
    }

    fun canDeleteRule(rule: SmartRule): Boolean = rule.system != true

    /** Exact category-name match, case-sensitive like the JS `===` (values are trimmed at the boundary). */
    private fun sameCategoryName(value: Any?, name: String): Boolean =
        value is String && JsCompat.trimJs(value) == JsCompat.trimJs(name)

    /**
     * Port of the smart-rules half of the JS `renameCustomCategory`: a
     * `category` condition and a `setCategory` action holding the old name
     * exactly follow the rename, so a later save/capture cannot resurrect it.
     * Matching stays case-sensitive (JS `===`). Other fields, and rules with
     * no reference, are returned unchanged (same instance when nothing
     * matches). If the remapped rule would no longer validate (e.g. the new
     * name is too long for an action value), the original rule is returned
     * rather than persisting a rule the store would silently drop.
     */
    fun renameCategoryInRule(rule: SmartRule, oldName: String, newName: String): SmartRule {
        if (oldName == newName) return rule
        var changed = false
        val actions = rule.actions.map { action ->
            if (action.type == RuleActionType.SET_CATEGORY && sameCategoryName(action.value, oldName)) {
                changed = true
                action.copy(value = newName)
            } else {
                action
            }
        }
        val conditions = rule.conditions.map { condition ->
            if (condition.field == RuleField.CATEGORY && sameCategoryName(condition.value, oldName)) {
                changed = true
                condition.copy(value = newName)
            } else {
                condition
            }
        }
        if (!changed) return rule
        val next = rule.copy(conditions = conditions, actions = actions)
        return if (validateRule(next) is ValidateRuleResult.Ok) next else rule
    }
}
