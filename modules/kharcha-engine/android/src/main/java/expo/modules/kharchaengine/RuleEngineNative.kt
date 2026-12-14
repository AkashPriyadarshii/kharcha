package expo.modules.kharchaengine

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Lite native mirror of src/utils/ruleEngine.ts applyRules for the SMS drain.
 *
 * Order decision (see KharchaCapturePipeline): builtin SmartRules enrich the
 * parsed row first (merchant/category); user rules passed in this JSON are
 * evaluated against that enriched row and a user setCategory/renameMerchant
 * wins as the later write. Validation stays at the JS boundary (validateRule
 * gates every StoredRule before this JSON is built); this evaluator only
 * re-checks the fields it depends on and skips a rule whose depended-on
 * shape is unreadable. Unknown keys are ignored here (JS already rejected
 * them). Any unexpected failure fails OPEN: Outcome.none, insert unmodified.
 */
internal object RuleEngineNative {

    private const val TAG = "KharchaRuleEngine"

    internal data class Tx(
        val amountPaise: Long,
        val isIncome: Boolean,
        val merchant: String,
        val category: String,
        val bank: String?,
        val mask: String?
    )

    internal data class Outcome(
        val blocked: Boolean,
        val categoryOverride: String?,
        val merchantOverride: String?,
        val matchedRuleId: String?
    ) {
        companion object {
            val none = Outcome(blocked = false, categoryOverride = null, merchantOverride = null, matchedRuleId = null)
        }
    }

    private data class ParsedCondition(
        val field: String,
        val op: String,
        val value: Any,
        val connector: String?
    )

    private data class ParsedAction(val type: String, val value: String?)

    private data class ParsedRule(
        val id: String,
        val priority: Long,
        val createdAtMs: Long,
        val conditions: List<ParsedCondition>,
        val actions: List<ParsedAction>
    )

    private val FIELD_OPS: Map<String, Set<String>> = mapOf(
        "amountPaise" to setOf("eq", "gt", "gte", "lt", "lte", "between"),
        "isIncome" to setOf("eq"),
        "merchant" to setOf("contains", "eq", "startsWith"),
        "category" to setOf("eq", "contains"),
        "bank" to setOf("eq", "contains"),
        "mask" to setOf("eq", "contains")
    )

    private val ACTION_TYPES = setOf("setCategory", "renameMerchant", "blockSave")

    private const val MAX_CACHED_RULE_SETS = 4

    // Parse-once cache (K1): the drain evaluates the same rulesJson for
    // every SMS, so parsed+sorted rules are cached keyed by the JSON
    // string itself (bounded LRU). A changed rulesJson is a new entry;
    // stale entries evict instead of being invalidated explicitly.
    private val parsedRulesCache = object : LinkedHashMap<String, List<ParsedRule>>(MAX_CACHED_RULE_SETS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<ParsedRule>>?): Boolean =
            size > MAX_CACHED_RULE_SETS
    }

    fun evaluate(rulesJson: String, tx: Tx): Outcome {
        try {
            if (rulesJson.isBlank()) return Outcome.none
            val trimmed = rulesJson.trim()
            if (trimmed == "[]") return Outcome.none
            val sorted = parsedRulesFor(trimmed)
            if (sorted.isEmpty()) return Outcome.none
            for (rule in sorted) {
                if (!ruleMatches(rule, tx)) continue
                if (rule.actions.any { it.type == "blockSave" }) {
                    return Outcome(
                        blocked = true,
                        categoryOverride = null,
                        merchantOverride = null,
                        matchedRuleId = rule.id
                    )
                }
                var category: String? = null
                var merchant: String? = null
                for (action in rule.actions) {
                    when (action.type) {
                        "setCategory" -> category = action.value
                        "renameMerchant" -> merchant = action.value
                    }
                }
                return Outcome(
                    blocked = false,
                    categoryOverride = category,
                    merchantOverride = merchant,
                    matchedRuleId = rule.id
                )
            }
            return Outcome.none
        } catch (e: Exception) {
            Log.w(TAG, "Rule evaluation failed open", e)
            return Outcome.none
        }
    }

    private fun parsedRulesFor(rulesJson: String): List<ParsedRule> {
        synchronized(parsedRulesCache) {
            parsedRulesCache[rulesJson]?.let { return it }
            val arr = JSONArray(rulesJson)
            val parsed = mutableListOf<ParsedRule>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                try {
                    parseRule(obj)?.let { parsed.add(it) }
                } catch (_: Exception) {
                    // One unreadable rule never blocks the rest, never the SMS.
                    continue
                }
            }
            val sorted = if (parsed.isEmpty()) {
                emptyList()
            } else {
                parsed.sortedWith { a, b ->
                    when {
                        a.priority != b.priority -> a.priority.compareTo(b.priority)
                        a.createdAtMs != b.createdAtMs -> b.createdAtMs.compareTo(a.createdAtMs)
                        else -> a.id.compareTo(b.id)
                    }
                }
            }
            parsedRulesCache[rulesJson] = sorted
            return sorted
        }
    }

    private fun parseRule(obj: JSONObject): ParsedRule? {
        val enabled = obj.opt("enabled") as? Boolean ?: return null
        if (!enabled) return null
        val id = (obj.opt("id") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val priority = asLongExact(obj.opt("priority")) ?: return null
        val createdAtMs = asLongExact(obj.opt("createdAtMs")) ?: return null
        if (createdAtMs < 0L) return null

        val condArr = obj.opt("conditions") as? JSONArray ?: return null
        if (condArr.length() < 1 || condArr.length() > 10) return null
        val conditions = mutableListOf<ParsedCondition>()
        for (i in 0 until condArr.length()) {
            val condObj = condArr.optJSONObject(i) ?: return null
            val field = condObj.opt("field") as? String ?: return null
            val ops = FIELD_OPS[field] ?: return null
            val op = condObj.opt("op") as? String ?: return null
            if (op !in ops) return null
            var connector: String? = null
            if (condObj.has("connector") && !condObj.isNull("connector")) {
                val rawConnector = condObj.opt("connector") as? String ?: return null
                if (rawConnector != "AND" && rawConnector != "OR") return null
                if (i > 0) connector = rawConnector
            }
            val value: Any = when (field) {
                "amountPaise" -> {
                    if (op == "between") {
                        val pair = condObj.opt("value") as? JSONArray ?: return null
                        if (pair.length() != 2) return null
                        val min = asLongExact(pair.opt(0)) ?: return null
                        val max = asLongExact(pair.opt(1)) ?: return null
                        if (min < 0L || max < 0L || min > max) return null
                        min to max
                    } else {
                        val amount = asLongExact(condObj.opt("value")) ?: return null
                        if (amount < 0L) return null
                        amount
                    }
                }
                "isIncome" -> condObj.opt("value") as? Boolean ?: return null
                else -> {
                    val rawValue = condObj.opt("value") as? String ?: return null
                    val text = rawValue.trim()
                    val allowEmpty = field == "bank" && op == "eq"
                    if (!allowEmpty && text.isEmpty()) return null
                    if (text.length > 120) return null
                    text
                }
            }
            conditions.add(ParsedCondition(field, op, value, connector))
        }

        val actionArr = obj.opt("actions") as? JSONArray ?: return null
        if (actionArr.length() < 1 || actionArr.length() > 5) return null
        val actions = mutableListOf<ParsedAction>()
        for (i in 0 until actionArr.length()) {
            val actionObj = actionArr.optJSONObject(i) ?: return null
            val type = actionObj.opt("type") as? String ?: return null
            if (type !in ACTION_TYPES) return null
            if (type == "blockSave") {
                if (actionObj.has("value") && !actionObj.isNull("value")) return null
                actions.add(ParsedAction(type, null))
            } else {
                val rawValue = actionObj.opt("value") as? String ?: return null
                val text = rawValue.trim()
                if (text.isEmpty() || text.length > 60) return null
                actions.add(ParsedAction(type, text))
            }
        }

        return ParsedRule(id, priority, createdAtMs, conditions, actions)
    }

    private fun asLongExact(raw: Any?): Long? {
        return when (raw) {
            is Number -> {
                val d = raw.toDouble()
                if (!d.isFinite() || d % 1.0 != 0.0) {
                    null
                } else if (d < Long.MIN_VALUE.toDouble() || d > Long.MAX_VALUE.toDouble()) {
                    null
                } else {
                    // Integral JSON numbers arrive as Int/Long; toLong is exact there.
                    if (raw is Double || raw is Float) d.toLong() else raw.toLong()
                }
            }
            else -> null
        }
    }

    private fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)

    private fun evalStringOp(op: String, haystack: String, needle: String): Boolean {
        val normalizedNeedle = normalize(needle)
        return when (op) {
            "eq" -> haystack == normalizedNeedle
            "contains" -> haystack.contains(normalizedNeedle)
            "startsWith" -> haystack.startsWith(normalizedNeedle)
            else -> false
        }
    }

    private fun evalCondition(cond: ParsedCondition, tx: Tx): Boolean {
        return when (cond.field) {
            "amountPaise" -> {
                val amount = tx.amountPaise
                when (cond.op) {
                    "eq" -> amount == (cond.value as Long)
                    "gt" -> amount > (cond.value as Long)
                    "gte" -> amount >= (cond.value as Long)
                    "lt" -> amount < (cond.value as Long)
                    "lte" -> amount <= (cond.value as Long)
                    "between" -> {
                        val (min, max) = cond.value as Pair<*, *>
                        amount >= (min as Long) && amount <= (max as Long)
                    }
                    else -> false
                }
            }
            "isIncome" -> tx.isIncome == (cond.value as Boolean)
            "merchant" -> evalStringOp(cond.op, normalize(tx.merchant), cond.value as String)
            "category" -> evalStringOp(cond.op, normalize(tx.category), cond.value as String)
            "bank" -> evalStringOp(cond.op, normalize(tx.bank ?: ""), cond.value as String)
            "mask" -> evalStringOp(cond.op, normalize(tx.mask ?: ""), cond.value as String)
            else -> false
        }
    }

    private fun ruleMatches(rule: ParsedRule, tx: Tx): Boolean {
        var result = false
        rule.conditions.forEachIndexed { index, cond ->
            val matched = evalCondition(cond, tx)
            result = if (index == 0) {
                matched
            } else if (cond.connector == "OR") {
                result || matched
            } else {
                result && matched
            }
        }
        return result
    }
}
