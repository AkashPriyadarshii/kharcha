package io.kharcha.engine

import org.json.JSONArray
import org.json.JSONObject
import uniffi.kharcha_core.RuleConnector
import uniffi.kharcha_core.RuleField
import uniffi.kharcha_core.RuleOp
import uniffi.kharcha_core.RuleValue
import uniffi.kharcha_core.UserAction
import uniffi.kharcha_core.UserCondition
import uniffi.kharcha_core.UserRule

/**
 * Thin JSON -> UniFFI [UserRule] mapper (LRU-cached by JSON string).
 * Sorting, condition matching, and action precedence live strictly in
 * `kharcha-core::rules::evaluate_user_rules`.
 */
object UserRuleJson {
    private const val MAX_CACHED_RULE_SETS = 4

    private val cache = object : LinkedHashMap<String, List<UserRule>>(MAX_CACHED_RULE_SETS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<UserRule>>?): Boolean =
            size > MAX_CACHED_RULE_SETS
    }

    fun parse(rulesJson: String): List<UserRule> {
        val trimmed = rulesJson.trim()
        if (trimmed.isEmpty() || trimmed == "[]") return emptyList()
        synchronized(cache) {
            cache[trimmed]?.let { return it }
            val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return emptyList()
            val out = ArrayList<UserRule>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                runCatching { parseRule(obj) }.getOrNull()?.let { out.add(it) }
            }
            cache[trimmed] = out
            return out
        }
    }

    private fun parseRule(obj: JSONObject): UserRule? {
        val enabled = obj.opt("enabled") as? Boolean ?: return null
        if (!enabled) return null
        val id = (obj.opt("id") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val priorityLong = asLongExact(obj.opt("priority")) ?: return null
        if (priorityLong < Int.MIN_VALUE.toLong() || priorityLong > Int.MAX_VALUE.toLong()) return null
        val createdAtMs = asLongExact(obj.opt("createdAtMs")) ?: return null
        if (createdAtMs < 0L) return null

        val condArr = obj.opt("conditions") as? JSONArray ?: return null
        if (condArr.length() !in 1..10) return null
        val conditions = ArrayList<UserCondition>(condArr.length())
        for (i in 0 until condArr.length()) {
            val c = condArr.optJSONObject(i) ?: return null
            val field = parseField(c.opt("field") as? String ?: return null) ?: return null
            val op = parseOp(c.opt("op") as? String ?: return null) ?: return null
            val connector = if (c.has("connector") && !c.isNull("connector")) {
                when (c.opt("connector") as? String) {
                    "AND" -> if (i > 0) RuleConnector.AND else null
                    "OR" -> if (i > 0) RuleConnector.OR else null
                    else -> return null
                }
            } else {
                null
            }
            val value = parseValue(field, op, c.opt("value")) ?: return null
            conditions.add(UserCondition(field = field, op = op, value = value, connector = connector))
        }

        val actionArr = obj.opt("actions") as? JSONArray ?: return null
        if (actionArr.length() !in 1..5) return null
        val actions = ArrayList<UserAction>(actionArr.length())
        for (i in 0 until actionArr.length()) {
            val a = actionArr.optJSONObject(i) ?: return null
            when (a.opt("type") as? String) {
                "blockSave" -> {
                    if (a.has("value") && !a.isNull("value")) return null
                    actions.add(UserAction.BlockSave)
                }
                "setCategory" -> {
                    val v = (a.opt("value") as? String)?.trim()?.takeIf { it.isNotEmpty() && it.length <= 60 } ?: return null
                    actions.add(UserAction.SetCategory(v))
                }
                "renameMerchant" -> {
                    val v = (a.opt("value") as? String)?.trim()?.takeIf { it.isNotEmpty() && it.length <= 60 } ?: return null
                    actions.add(UserAction.RenameMerchant(v))
                }
                else -> return null
            }
        }
        return UserRule(
            id = id,
            priority = priorityLong.toInt(),
            createdAtMs = createdAtMs,
            enabled = true,
            conditions = conditions,
            actions = actions,
        )
    }

    private fun parseField(raw: String): RuleField? = when (raw) {
        "amountPaise" -> RuleField.AMOUNT_PAISE
        "isIncome" -> RuleField.IS_INCOME
        "merchant" -> RuleField.MERCHANT
        "category" -> RuleField.CATEGORY
        "bank" -> RuleField.BANK
        "mask" -> RuleField.MASK
        "paymentMethod" -> RuleField.PAYMENT_METHOD
        "sender" -> RuleField.SENDER
        "note" -> RuleField.NOTE
        else -> null
    }

    private fun parseOp(raw: String): RuleOp? = when (raw) {
        "eq" -> RuleOp.EQ
        "neq" -> RuleOp.NEQ
        "contains" -> RuleOp.CONTAINS
        "startsWith" -> RuleOp.STARTS_WITH
        "gt" -> RuleOp.GT
        "gte" -> RuleOp.GTE
        "lt" -> RuleOp.LT
        "lte" -> RuleOp.LTE
        "between" -> RuleOp.BETWEEN
        else -> null
    }

    private fun parseValue(field: RuleField, op: RuleOp, raw: Any?): RuleValue? {
        return when (field) {
            RuleField.AMOUNT_PAISE -> if (op == RuleOp.BETWEEN) {
                val pair = raw as? JSONArray ?: return null
                if (pair.length() != 2) return null
                val min = asLongExact(pair.opt(0)) ?: return null
                val max = asLongExact(pair.opt(1)) ?: return null
                if (min < 0L || max < 0L || min > max) return null
                RuleValue.Between(min, max)
            } else {
                val amount = asLongExact(raw) ?: return null
                if (amount < 0L) return null
                RuleValue.Paise(amount)
            }
            RuleField.IS_INCOME -> (raw as? Boolean)?.let { RuleValue.Bool(it) }
            else -> {
                val text = (raw as? String)?.trim() ?: return null
                val allowEmpty = field == RuleField.BANK && op == RuleOp.EQ
                if ((!allowEmpty && text.isEmpty()) || text.length > 120) return null
                RuleValue.Text(text)
            }
        }
    }

    private fun asLongExact(raw: Any?): Long? = when (raw) {
        is Number -> {
            val d = raw.toDouble()
            if (!d.isFinite() || d % 1.0 != 0.0) null
            else if (d < Long.MIN_VALUE.toDouble() || d > Long.MAX_VALUE.toDouble()) null
            else if (raw is Double || raw is Float) d.toLong() else raw.toLong()
        }
        else -> null
    }
}
