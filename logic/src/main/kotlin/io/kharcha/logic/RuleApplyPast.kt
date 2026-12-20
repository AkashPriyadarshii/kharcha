package io.kharcha.logic

import java.util.Locale

/**
 * Port of `ruleApplyPast.ts` (Batch 7 H4a): pure apply-to-past + rules
 * import/export helpers.
 *
 * Mechanical parity notes / traps handled here:
 * - `applyRulesToPast` reuses [RuleEngine.applyRules] so matching semantics
 *   cannot drift. Untouched rows keep their exact reference; changed rows are
 *   copies made by [RulePastTx.withRuleFields] (the Kotlin equivalent of the
 *   JS `{ ...tx, category, merchant }` spread, preserving every extra field).
 * - Deleted (`isDeleted == true`) and user-edited (`userEdited == true`) rows
 *   are skipped entirely: same reference out, never counted as matched,
 *   changed, or blocked. JS truthiness on optional flags maps to `== true`.
 * - `blockSave` on existing rows is report-only: same reference out,
 *   `blockedCount` counts it, `perRule.matched` counts it, `changed` does not.
 * - `perRule` is ordered by engine order (priority asc, createdAtMs desc,
 *   id asc) for rules with metadata, else by id. Kotlin `sortedWith` is a
 *   stable TimSort like modern V8 `Array.sort`; all ids in a bucket are
 *   distinct so stability is not load-bearing here.
 * - `stripUsageCount` is an identity no-op for the typed [SmartRule] input of
 *   `applyRulesToPast`: `usageCount` cannot exist on the Kotlin data class
 *   (RuleEngine rejects unknown keys at validation). The import/export paths
 *   keep the JS behaviour because they take raw JSON/maps.
 * - JSON has no library in `:logic`, so [RuleJson] is a strict recursive
 *   descent parser/printer matching `JSON.parse` / `JSON.stringify(v, null, 2)`
 *   (2-space pretty output, object key order preserved, JS number formatting).
 */

interface RulePastTx<T : RulePastTx<T>> {
    val amountPaise: Long
    val isIncome: Boolean
    val merchant: String
    val category: String
    val bankName: String?
    val accountMask: String?
    val isDeleted: Boolean?
    val userEdited: Boolean?

    /** JS `{ ...tx, category, merchant }`: a shallow copy with those two fields replaced. */
    fun withRuleFields(category: String, merchant: String): T
}

data class RulePerRuleCount(
    val ruleId: String,
    val matched: Int,
    val changed: Int,
)

data class ApplyRulesToPastResult<T : RulePastTx<T>>(
    val txs: List<T>,
    val changedCount: Int,
    val blockedCount: Int,
    val perRule: List<RulePerRuleCount>,
)

data class ParseRulesImportResult(
    val rules: List<SmartRule>,
    val skipped: Int,
    val errors: List<String>,
)

object RuleApplyPast {
    private const val MAX_ACCEPTED_RULES = 100
    private const val MAX_IMPORT_ERRORS = 20
    private const val MAX_ERROR_LENGTH = 120

    private data class RuleOrder(val priority: Long, val createdAtMs: Long)

    private class Counter(val ruleId: String) {
        var matched: Int = 0
        var changed: Int = 0
    }

    /** Strips only the store-managed usageCount key from a raw rule object. */
    private fun stripUsageCount(rule: Any?): Any? {
        if (rule !is Map<*, *>) return rule
        if (!rule.containsKey("usageCount")) return rule
        val copy = LinkedHashMap<Any?, Any?>(rule)
        copy.remove("usageCount")
        return copy
    }

    /** Engine evaluation order: priority asc, createdAtMs desc, id asc. */
    private fun compareRuleOrder(a: RuleOrder, aId: String, b: RuleOrder, bId: String): Int {
        // Values are validated safe integers, so compareTo has the same sign as
        // the JS subtraction without any Long overflow risk.
        if (a.priority != b.priority) return a.priority.compareTo(b.priority)
        if (a.createdAtMs != b.createdAtMs) return b.createdAtMs.compareTo(a.createdAtMs)
        return aId.compareTo(bId)
    }

    /**
     * Ordering metadata (priority/createdAtMs) per rule id, taken from the
     * validated enabled rules in engine order (first per id wins).
     */
    private fun orderMetaById(rules: List<SmartRule>): Map<String, RuleOrder> {
        val candidates = mutableListOf<SmartRule>()
        for (raw in rules) {
            val res = RuleEngine.validateRule(raw)
            if (res !is ValidateRuleResult.Ok || !res.rule.enabled) continue
            candidates.add(res.rule)
        }
        candidates.sortWith(
            Comparator { a, b ->
                compareRuleOrder(
                    RuleOrder(a.priority, a.createdAtMs), a.id,
                    RuleOrder(b.priority, b.createdAtMs), b.id,
                )
            },
        )
        val meta = LinkedHashMap<String, RuleOrder>()
        for (c in candidates) {
            if (!meta.containsKey(c.id)) meta[c.id] = RuleOrder(c.priority, c.createdAtMs)
        }
        return meta
    }

    fun <T : RulePastTx<T>> applyRulesToPast(
        rules: List<SmartRule>,
        txs: List<T>,
    ): ApplyRulesToPastResult<T> {
        // stripUsageCount is an identity no-op on typed SmartRule (see header).
        val effectiveRules = rules
        val meta = orderMetaById(effectiveRules)
        val perRuleMap = LinkedHashMap<String, Counter>()
        var changedCount = 0
        var blockedCount = 0

        val out = txs.map { tx ->
            if (tx.isDeleted == true || tx.userEdited == true) return@map tx

            val mapped = RuleTxLike(
                amountPaise = tx.amountPaise,
                isIncome = tx.isIncome,
                merchant = tx.merchant,
                category = tx.category,
                bank = tx.bankName ?: "",
                mask = tx.accountMask ?: "",
            )
            val outcome = RuleEngine.applyRules(effectiveRules, mapped)
            val matchedId = outcome.matchedRuleId ?: return@map tx

            val entry = perRuleMap.getOrPut(matchedId) { Counter(matchedId) }
            entry.matched += 1

            if (outcome.blocked) {
                blockedCount += 1
                return@map tx
            }
            val nextCategory = outcome.category ?: tx.category
            val nextMerchant = outcome.merchant ?: tx.merchant
            if (nextCategory == tx.category && nextMerchant == tx.merchant) return@map tx

            changedCount += 1
            entry.changed += 1
            tx.withRuleFields(nextCategory, nextMerchant)
        }

        val perRule = perRuleMap.values
            .map { RulePerRuleCount(it.ruleId, it.matched, it.changed) }
            .sortedWith(
                Comparator { a, b ->
                    val ma = meta[a.ruleId]
                    val mb = meta[b.ruleId]
                    if (ma != null && mb != null) {
                        compareRuleOrder(ma, a.ruleId, mb, b.ruleId)
                    } else {
                        a.ruleId.compareTo(b.ruleId)
                    }
                },
            )

        return ApplyRulesToPastResult(out, changedCount, blockedCount, perRule)
    }

    private fun pushError(errors: MutableList<String>, msg: String) {
        if (errors.size >= MAX_IMPORT_ERRORS) return
        errors.add(if (msg.length > MAX_ERROR_LENGTH) msg.substring(0, MAX_ERROR_LENGTH) else msg)
    }

    fun parseRulesImport(text: String): ParseRulesImportResult {
        val parsed = try {
            RuleJson.parse(text)
        } catch (_: RuleJson.ParseFail) {
            return ParseRulesImportResult(emptyList(), 0, listOf("not-json"))
        }

        val rows: List<*> = when {
            parsed is List<*> -> parsed
            parsed is Map<*, *> && parsed["rules"] is List<*> -> parsed["rules"] as List<*>
            else -> return ParseRulesImportResult(emptyList(), 0, listOf("invalid-root"))
        }

        val rules = mutableListOf<SmartRule>()
        val seenIds = HashSet<String>()
        val errors = mutableListOf<String>()
        var skipped = 0

        rows.forEachIndexed { i, entry ->
            val res = RuleEngine.validateRule(entry)
            if (res !is ValidateRuleResult.Ok) {
                skipped += 1
                val first = (res as ValidateRuleResult.Err).errors.firstOrNull() ?: "invalid-rule"
                pushError(errors, "row $i: $first")
                return@forEachIndexed
            }
            if (seenIds.contains(res.rule.id)) {
                skipped += 1
                pushError(errors, "row $i: duplicate-id")
                return@forEachIndexed
            }
            if (rules.size >= MAX_ACCEPTED_RULES) {
                skipped += 1
                pushError(errors, "row $i: cap-exceeded")
                return@forEachIndexed
            }
            seenIds.add(res.rule.id)
            rules.add(res.rule)
        }

        return ParseRulesImportResult(rules, skipped, errors)
    }

    fun serializeRulesExport(rules: List<Any?>): String {
        val exported = mutableListOf<SmartRule>()
        for (raw in rules) {
            val res = RuleEngine.validateRule(stripUsageCount(raw))
            if (res is ValidateRuleResult.Ok) exported.add(res.rule)
        }
        val envelope = linkedMapOf<String, Any?>(
            "app" to "kharcha-rules",
            "version" to 1L,
            "rules" to exported.map { ruleToJsonMap(it) },
        )
        return RuleJson.stringify(envelope)
    }

    /**
     * `SmartRule` as the JS `validateRule` result object: key order
     * id, name, enabled, priority, createdAtMs, conditions, actions, system
     * (system is appended last, exactly like the JS object assignment).
     */
    private fun ruleToJsonMap(rule: SmartRule): LinkedHashMap<String, Any?> {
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
        return map
    }
}

/**
 * Strict JSON parser/printer (stdlib only) shared by the rules import/export
 * path. Parsed values are Map/List/String/Long/Double/Boolean/null; integral
 * numbers inside the JS safe range become Long so they feed
 * `RuleEngine.validateRule` exactly like JS numbers do.
 *
 * Follow-up: this duplicates the private parser in `BackupPreview.kt`; a
 * single shared internal JSON helper is a later cleanup (that file is out of
 * scope for this slice and is left untouched).
 */
internal object RuleJson {
    class ParseFail : Exception()

    /**
     * Kotlin-only divergence: JS `JSON.parse` has no depth cap, this guard
     * (matching BackupPreview) exists only to keep recursion off the stack.
     */
    private const val MAX_DEPTH = 512

    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.parseValue()
        parser.skipWs()
        if (parser.index != text.length) throw ParseFail()
        return value
    }

    private class Parser(private val s: String) {
        var index: Int = 0
        private var depth: Int = 0

        fun skipWs() {
            while (index < s.length && (s[index] == ' ' || s[index] == '\t' || s[index] == '\n' || s[index] == '\r')) index++
        }

        private fun peek(): Char = if (index < s.length) s[index] else throw ParseFail()

        fun parseValue(): Any? {
            skipWs()
            return when (peek()) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                '-', in '0'..'9' -> parseNumber()
                else -> throw ParseFail()
            }
        }

        private fun expect(lit: String) {
            if (!s.regionMatches(index, lit, 0, lit.length)) throw ParseFail()
            index += lit.length
        }

        private fun parseObject(): Map<String, Any?> {
            if (++depth > MAX_DEPTH) throw ParseFail()
            index++ // {
            val out = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek() == '}') { index++; depth--; return out }
            while (true) {
                skipWs()
                if (peek() != '"') throw ParseFail()
                val key = parseString()
                skipWs()
                if (peek() != ':') throw ParseFail()
                index++
                out[key] = parseValue()
                skipWs()
                when (peek()) {
                    ',' -> index++
                    '}' -> { index++; depth--; return out }
                    else -> throw ParseFail()
                }
            }
        }

        private fun parseArray(): List<Any?> {
            if (++depth > MAX_DEPTH) throw ParseFail()
            index++ // [
            val out = mutableListOf<Any?>()
            skipWs()
            if (peek() == ']') { index++; depth--; return out }
            while (true) {
                out.add(parseValue())
                skipWs()
                when (peek()) {
                    ',' -> index++
                    ']' -> { index++; depth--; return out }
                    else -> throw ParseFail()
                }
            }
        }

        private fun parseString(): String {
            if (peek() != '"') throw ParseFail()
            index++ // opening quote
            val sb = StringBuilder()
            while (true) {
                if (index >= s.length) throw ParseFail()
                val c = s[index++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> sb.append(parseEscape())
                    c < ' ' -> throw ParseFail()
                    else -> sb.append(c)
                }
            }
        }

        private fun parseEscape(): Char {
            if (index >= s.length) throw ParseFail()
            return when (val e = s[index++]) {
                '"' -> '"'
                '\\' -> '\\'
                '/' -> '/'
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> {
                    if (index + 4 > s.length) throw ParseFail()
                    var code = 0
                    for (k in 0 until 4) {
                        val h = s[index + k]
                        val digit = when (h) {
                            in '0'..'9' -> h - '0'
                            in 'a'..'f' -> h - 'a' + 10
                            in 'A'..'F' -> h - 'A' + 10
                            else -> throw ParseFail()
                        }
                        code = code * 16 + digit
                    }
                    index += 4
                    code.toChar()
                }
                else -> throw ParseFail()
            }
        }

        private fun parseNumber(): Any {
            val start = index
            if (s[index] == '-') index++
            if (index >= s.length) throw ParseFail()
            when (s[index]) {
                '0' -> index++
                in '1'..'9' -> while (index < s.length && s[index] in '0'..'9') index++
                else -> throw ParseFail()
            }
            if (index < s.length && s[index] == '.') {
                index++
                if (index >= s.length || s[index] !in '0'..'9') throw ParseFail()
                while (index < s.length && s[index] in '0'..'9') index++
            }
            if (index < s.length && (s[index] == 'e' || s[index] == 'E')) {
                index++
                if (index < s.length && (s[index] == '+' || s[index] == '-')) index++
                if (index >= s.length || s[index] !in '0'..'9') throw ParseFail()
                while (index < s.length && s[index] in '0'..'9') index++
            }
            val d = s.substring(start, index).toDouble()
            // JS numbers are doubles: keep the Long form only when the value is
            // an exactly representable safe integer (Number.isSafeInteger).
            // Note: JS -0 becomes Long 0 here; nothing in this module observes
            // the sign of zero (unobservable divergence).
            if (d.isFinite() && d == Math.floor(d) && Math.abs(d) <= JsCompat.MAX_SAFE_LONG.toDouble()) {
                return d.toLong()
            }
            return d
        }
    }

    fun stringify(value: Any?): String = stringify(value, 0)

    private fun stringify(value: Any?, indent: Int): String = when (value) {
        null -> "null"
        is String -> quote(value)
        is Boolean -> value.toString()
        is Long -> value.toString()
        is Int -> value.toString()
        is Short -> value.toString()
        is Byte -> value.toString()
        is Double -> JsCompat.jsNumberToString(value)
        is Float -> JsCompat.jsNumberToString(value.toDouble())
        is Map<*, *> -> {
            if (value.isEmpty()) {
                "{}"
            } else {
                val pad = "  ".repeat(indent + 1)
                val end = "  ".repeat(indent)
                value.entries.joinToString(",\n", "{\n", "\n$end}") { (k, v) ->
                    "$pad${quote(k.toString())}: ${stringify(v, indent + 1)}"
                }
            }
        }
        is List<*> -> {
            if (value.isEmpty()) {
                "[]"
            } else {
                val pad = "  ".repeat(indent + 1)
                val end = "  ".repeat(indent)
                value.joinToString(",\n", "[\n", "\n$end]") { "$pad${stringify(it, indent + 1)}" }
            }
        }
        else -> quote(value.toString())
    }

    /** `JSON.stringify` string escaping, including well-formed lone-surrogate escapes. */
    private fun quote(s: String): String {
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
}
