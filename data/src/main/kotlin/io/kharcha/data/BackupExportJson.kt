package io.kharcha.data

import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.TrackedBill
import java.math.BigDecimal

/**
 * Serializes a [buildBackupPayload] map to the exact wire JSON the JS oracle
 * emits with `JSON.stringify(payload)`.
 *
 * Covering the reverse half of M5 interop: the restore path already parses JS
 * backups ([extractBackupSettingsPatch]); this writer lets the JS oracle
 * restore a Kotlin-produced backup.
 *
 * Encoded types are exactly the ones the payload can hold: [Map] (insertion
 * order = JS own-property order), [List], [String], [Boolean], `null`, the
 * numeric types and the typed settings rows. Anything else is a programming
 * error and throws.
 *
 * Fidelity notes:
 * - Strings follow ES2019 well-formed `JSON.stringify`: quote, backslash and
 *   C0 controls are escaped, everything else (emoji, `₹`, `ü`, U+2028) is raw
 *   UTF-8; unpaired surrogates become lowercase `\uXXXX`.
 * - Numbers follow ECMAScript `Number::toString`: integral doubles print
 *   without a decimal point, the rest use the shortest round-trip digits from
 *   [Double.toString] reformatted to the JS plain/exponent thresholds.
 * - Integral [Long]s print as decimal digits; the payload's Longs are JS safe
 *   integers (sanitizers clamp to [MAX_JS_SAFE_LONG]), so this matches JS.
 */
object BackupExportJson {

    fun encode(value: Any?): String {
        val sb = StringBuilder()
        write(sb, value)
        return sb.toString()
    }

    private fun write(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is String -> writeString(sb, value)
            is Boolean -> sb.append(if (value) "true" else "false")
            is Long -> sb.append(value)
            is Int -> sb.append(value)
            is Short -> sb.append(value)
            is Byte -> sb.append(value)
            is Double -> sb.append(jsNumber(value))
            is Float -> sb.append(jsNumber(value.toDouble()))
            is Map<*, *> -> writeMap(sb, value)
            is List<*> -> writeList(sb, value)
            is TrackedBill -> writeMap(sb, trackedBillAsWireMap(value))
            is GoalRow -> writeMap(sb, goalAsWireMap(value))
            is ChallengeRow -> writeMap(sb, challengeAsWireMap(value))
            is BudgetRow -> writeMap(sb, budgetAsWireMap(value))
            is AccountRow -> writeMap(sb, accountAsWireMap(value))
            is StoredRule -> writeMap(sb, storedRuleAsWireMap(value))
            is CategoryEntry -> writeMap(sb, categoryEntryAsWireMap(value))
            is ConsciencePrefs -> writeMap(sb, consciencePrefsAsWireMap(value))
            else -> throw IllegalArgumentException(
                "BackupExportJson cannot encode ${value::class.java.name}: not a JSON value or backup row",
            )
        }
    }

    private fun writeMap(sb: StringBuilder, map: Map<*, *>) {
        sb.append('{')
        var first = true
        for ((key, entryValue) in map) {
            if (key !is String) {
                throw IllegalArgumentException("BackupExportJson map keys must be String, got ${key?.let { it::class.java.name }}")
            }
            if (!first) sb.append(',')
            first = false
            writeString(sb, key)
            sb.append(':')
            write(sb, entryValue)
        }
        sb.append('}')
    }

    private fun writeList(sb: StringBuilder, list: List<*>) {
        sb.append('[')
        for ((index, item) in list.withIndex()) {
            if (index > 0) sb.append(',')
            write(sb, item)
        }
        sb.append(']')
    }

    // ---- JS string quoting ----

    private fun writeString(sb: StringBuilder, s: String) {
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
                c < ' ' -> appendUnicodeEscape(sb, c.code)
                c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> {
                    sb.append(c).append(s[i + 1])
                    i++
                }
                c.isSurrogate() -> appendUnicodeEscape(sb, c.code)
                else -> sb.append(c)
            }
            i++
        }
        sb.append('"')
    }

    private fun Char.isSurrogate(): Boolean = isHighSurrogate() || isLowSurrogate()

    private fun appendUnicodeEscape(sb: StringBuilder, code: Int) {
        sb.append("\\u").append(code.toString(16).padStart(4, '0'))
    }

    // ---- JS number formatting ----

    /**
     * ECMAScript `Number::toString` (JSON.stringify's number form). Uses
     * [Double.toString] for the shortest round-trip digits, then applies the
     * spec's layout: plain decimal for `1e-6 <= |x| < 1e21`, exponent form
     * (`1e+21`, `1e-7`) outside that window. Non-finite values stringify to
     * `null`, as in JSON.stringify.
     */
    fun jsNumber(value: Double): String {
        if (!value.isFinite()) return "null"
        if (value == 0.0) return "0" // also -0.0: JSON.stringify(-0) === "0"
        val negative = value < 0.0
        val bd = BigDecimal.valueOf(kotlin.math.abs(value)).stripTrailingZeros()
        val digits = bd.unscaledValue().toString()
        val k = digits.length
        val n = k - bd.scale() // value = 0.<digits> * 10^n
        val body = when {
            n in k..21 -> digits + "0".repeat(n - k)
            n in 1..21 -> digits.substring(0, n) + "." + digits.substring(n)
            n in -5..0 -> "0." + "0".repeat(-n) + digits
            else -> {
                val exponent = n - 1
                val mantissa = if (k == 1) digits else digits[0] + "." + digits.substring(1)
                mantissa + "e" + (if (exponent >= 0) "+" else "-") + kotlin.math.abs(exponent)
            }
        }
        return if (negative) "-$body" else body
    }

    // ---- Typed rows -> JS wire maps (key order mirrors the JS object literals) ----

    private fun trackedBillAsWireMap(b: TrackedBill): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m["id"] = b.id
        m["merchant"] = b.merchant
        m["amountPaise"] = b.amountPaise
        m["cadence"] = b.cadence.wire
        m["nextDueMs"] = b.nextDueMs
        if (b.anchorMs != null) m["anchorMs"] = b.anchorMs
        m["lastPaidMs"] = b.lastPaidMs
        m["paymentsMade"] = b.paymentsMade
        m["totalPayments"] = b.totalPayments
        m["fundingAccountKey"] = b.fundingAccountKey
        m["active"] = b.active
        m["note"] = b.note
        return m
    }

    private fun goalAsWireMap(g: GoalRow): Map<String, Any?> = linkedMapOf(
        "id" to g.id,
        "name" to g.name,
        "targetPaise" to g.targetPaise,
        "targetDateMs" to g.targetDateMs,
        "createdAtMs" to g.createdAtMs,
        "linkedTxIds" to g.linkedTxIds,
        "active" to g.active,
    )

    private fun challengeAsWireMap(c: ChallengeRow): Map<String, Any?> = linkedMapOf(
        "id" to c.id,
        "name" to c.name,
        "dailyLimitPaise" to c.dailyLimitPaise,
        "graceDaysAllowed" to c.graceDaysAllowed,
        "startMs" to c.startMs,
        "endMs" to c.endMs,
        "createdAtMs" to c.createdAtMs,
        "active" to c.active,
    )

    private fun budgetAsWireMap(b: BudgetRow): Map<String, Any?> = linkedMapOf(
        "id" to b.id,
        "category" to b.category,
        "kind" to b.kind.wire,
        "basePaise" to b.basePaise,
        "rolloverEnabled" to b.rolloverEnabled,
        "cycleStartDay" to b.cycleStartDay,
        "createdAtMs" to b.createdAtMs,
        "active" to b.active,
    )

    /** JS sanitizeAccounts emits the parsed bank/mask next to the key. */
    private fun accountAsWireMap(a: AccountRow): Map<String, Any?> = linkedMapOf(
        "key" to a.key,
        "bankName" to a.bankName,
        "accountMask" to a.accountMask,
        "type" to a.type.wire,
        "inferred" to a.inferred,
        "creditLimitPaise" to a.creditLimitPaise,
        "statementDay" to a.statementDay,
        "createdAtMs" to a.createdAtMs,
        "active" to a.active,
    )

    /** JS validateRule returns id,name,enabled,priority,createdAtMs,conditions,actions,(system). */
    private fun storedRuleAsWireMap(r: StoredRule): Map<String, Any?> {
        val rule = r.rule
        val m = LinkedHashMap<String, Any?>()
        m["id"] = rule.id
        m["name"] = rule.name
        m["enabled"] = rule.enabled
        m["priority"] = rule.priority
        m["createdAtMs"] = rule.createdAtMs
        m["conditions"] = rule.conditions.map { c ->
            val condition = LinkedHashMap<String, Any?>()
            condition["field"] = c.field.wire
            condition["op"] = c.op
            condition["value"] = c.value
            val connector = c.connector
            if (connector != null) condition["connector"] = connector.wire
            condition
        }
        m["actions"] = rule.actions.map { a ->
            val action = LinkedHashMap<String, Any?>()
            action["type"] = a.type.wire
            if (a.value != null) action["value"] = a.value
            action
        }
        if (rule.system != null) m["system"] = rule.system
        m["usageCount"] = r.usageCount
        return m
    }

    private fun categoryEntryAsWireMap(e: CategoryEntry): Map<String, Any?> = linkedMapOf(
        "id" to e.id,
        "name" to e.name,
        "parentId" to e.parentId,
        "system" to e.system,
        "hidden" to e.hidden,
        "sortOrder" to e.sortOrder,
    )

    private fun consciencePrefsAsWireMap(p: ConsciencePrefs): Map<String, Any?> = linkedMapOf(
        "burst" to p.burst,
        "lateNight" to p.lateNight,
        "weeklySpike" to p.weeklySpike,
    )
}
