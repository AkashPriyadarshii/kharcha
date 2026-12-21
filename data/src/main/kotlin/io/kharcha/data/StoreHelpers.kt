package io.kharcha.data

import io.kharcha.engine.StoredTransaction
import io.kharcha.logic.AccountIdentityInput
import io.kharcha.logic.AccountKey
import io.kharcha.logic.BillCadence
import io.kharcha.logic.CategoryEntry
import io.kharcha.logic.CategoryRegistry
import io.kharcha.logic.MerchantCategory
import io.kharcha.logic.NumberGrouping
import io.kharcha.logic.RuleAction
import io.kharcha.logic.RuleApplyPast
import io.kharcha.logic.RuleCondition
import io.kharcha.logic.RuleEngine
import io.kharcha.logic.RulePastTx
import io.kharcha.logic.SmartRule
import io.kharcha.logic.TrackedBill
import io.kharcha.logic.ValidateRuleResult
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Mechanical port of the remaining pure logic in `kharcha/src/utils/storeHelpers.ts`
 * (PORT_PLAN §4/§5). Lives in `data` because several functions depend on the
 * already-ported [ConsciencePrefs]/[CorrectionEventCounters] sanitizers, while
 * `data` itself depends on `logic` for [RuleEngine]/[AccountKey]/[TrackedBill].
 *
 * Behaviour is matched to the JS oracle literally, including JS whitespace
 * trimming, `Math.round` (half toward +Infinity), `Number.isSafeInteger`
 * bounds, UTF-16 string lengths and object insertion order.
 */

// ---- JS compatibility helpers (JsCompat in logic is module-internal) ----

private fun isJsWhitespace(c: Char): Boolean = when (c) {
    ' ', '\t', '\n', '\u000B', '\u000C', '\r', '\u00A0', '\u1680',
    '\u2028', '\u2029', '\u202F', '\u205F', '\u3000', '\uFEFF',
    -> true
    else -> c in '\u2000'..'\u200A'
}

private fun trimJs(s: String): String {
    var start = 0
    var end = s.length
    while (start < end && isJsWhitespace(s[start])) start++
    while (end > start && isJsWhitespace(s[end - 1])) end--
    return s.substring(start, end)
}

private fun trimEndJs(s: String): String {
    var end = s.length
    while (end > 0 && isJsWhitespace(s[end - 1])) end--
    return s.substring(0, end)
}

internal const val MAX_JS_SAFE_LONG: Long = 9_007_199_254_740_991L // 2^53 - 1
private const val MIN_JS_SAFE_LONG: Long = -9_007_199_254_740_991L

/** JS `typeof v === 'number'` as a Double (NaN/Infinity included). */
private fun jsNumber(v: Any?): Double? = when (v) {
    is Double -> v
    is Float -> v.toDouble()
    is Long -> v.toDouble()
    is Int -> v.toDouble()
    is Short -> v.toDouble()
    is Byte -> v.toDouble()
    else -> null
}

/** JS `typeof v === 'number' && Number.isFinite(v)`. */
private fun jsFinite(v: Any?): Double? = jsNumber(v)?.takeIf { it.isFinite() }

/** JS `Number.isSafeInteger(v)` -> Long?, else null. */
private fun jsSafeInteger(v: Any?): Long? {
    val d = jsNumber(v) ?: return null
    if (!d.isFinite() || d % 1.0 != 0.0) return null
    if (d < MIN_JS_SAFE_LONG.toDouble() || d > MAX_JS_SAFE_LONG.toDouble()) return null
    return d.toLong()
}

/** JS `Math.round` (Java's Math.round is the same half-toward-positive rule). */
private fun jsRound(d: Double): Long = java.lang.Math.round(d)

/** JS `Math.trunc`. */
private fun jsTrunc(d: Double): Double = if (d < 0) kotlin.math.ceil(d) else kotlin.math.floor(d)

private fun isObj(v: Any?): Boolean = v is Map<*, *>

private fun isArr(v: Any?): Boolean = v is List<*>

private fun asObj(v: Any?): Map<*, *>? = v as? Map<*, *>

private fun asArr(v: Any?): List<*>? = v as? List<*>

private fun jsString(v: Any?): String? = v as? String

private fun jsBool(v: Any?): Boolean? = v as? Boolean

/** JS code-point iteration length. */
private fun codePointLength(s: String): Int = s.codePointCount(0, s.length)

private fun codePointTake(s: String, n: Int): String {
    if (n >= codePointLength(s)) return s
    return s.substring(0, s.offsetByCodePoints(0, n))
}

private fun hasTxControlChar(s: String): Boolean =
    s.any { it.code <= 0x1f || it.code in 0x7f..0x9f }

private fun hasBillControlChar(s: String): Boolean =
    s.any { it.code <= 0x1f || it.code == 0x7f }

// JS insight-dismissal keys reject only C0 + DEL ([\u0000-\u001f\u007f]),
// narrower than the tx outcome-field set which also rejects C1 (\u007f-\u009f).
private fun hasInsightKeyControlChar(s: String): Boolean =
    s.any { it.code <= 0x1f || it.code == 0x7f }

private fun String.lowerRoot(): String = lowercase(Locale.ROOT)

// ---- Basic sanitizers ----

const val PROFILE_NAME_MAX_LENGTH: Int = 40
const val LOCK_TIMEOUT_MAX_MS: Long = 1_800_000L
const val BACKUP_INTERVAL_MAX_HOURS: Long = 720L
const val BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX: Int = 500
const val EVIDENCE_SNIPPET_MAX_CODEPOINTS: Int = 120

private const val DAY_MS: Long = 86_400_000L

enum class ThemeMode(val wire: String) {
    LIGHT("light"), DARK("dark"), SYSTEM("system");

    companion object {
        fun fromWire(s: String?): ThemeMode? = entries.firstOrNull { it.wire == s }
    }
}

enum class DateFormatPref(val wire: String) {
    DMY("DMY"), MDY("MDY"), ISO("ISO");

    companion object {
        fun fromWire(s: String?): DateFormatPref? = entries.firstOrNull { it.wire == s }
    }
}

val DEFAULT_NUMBER_FORMAT: NumberGrouping = NumberGrouping.IN
val DEFAULT_DATE_FORMAT: DateFormatPref = DateFormatPref.DMY

private fun numberGroupingWire(g: NumberGrouping): String =
    if (g == NumberGrouping.INTL) "intl" else "in"

fun sanitizeThemeMode(raw: Any?): ThemeMode? = ThemeMode.fromWire(jsString(raw))

fun sanitizeNumberFormat(raw: Any?): NumberGrouping? = when (jsString(raw)) {
    "in" -> NumberGrouping.IN
    "intl" -> NumberGrouping.INTL
    else -> null
}

fun sanitizeDateFormat(raw: Any?): DateFormatPref? = DateFormatPref.fromWire(jsString(raw))

fun sanitizeProfileName(raw: Any?): String? {
    val s = jsString(raw) ?: return null
    return trimJs(s).take(PROFILE_NAME_MAX_LENGTH)
}

fun sanitizeLockTimeoutMs(raw: Any?): Double? {
    val n = jsFinite(raw) ?: return null
    return minOf(LOCK_TIMEOUT_MAX_MS.toDouble(), maxOf(0.0, n))
}

fun sanitizeBackupIntervalHours(raw: Any?): Long? {
    val n = jsFinite(raw) ?: return null
    val rounded = jsRound(n)
    if (rounded <= 0L) return 0L
    return minOf(rounded, BACKUP_INTERVAL_MAX_HOURS)
}

fun isScheduledBackupDue(lastBackupAtMs: Any?, intervalHours: Any?, nowMs: Any? = null): Boolean {
    val clean = sanitizeBackupIntervalHours(intervalHours)
    if (clean == null || clean == 0L) return false
    val last = jsFinite(lastBackupAtMs)
    if (last == null || last <= 0.0) return true
    val now = jsFinite(nowMs) ?: System.currentTimeMillis().toDouble()
    return now - last >= clean * 3_600_000.0
}

/**
 * Returns a Long millisecond timestamp. The JS oracle returns a number, so a
 * fractional `lastSmsSyncMs` keeps its fraction through the max() and is only
 * truncated by the Long return (integral inputs are exact).
 */
fun computeSmsDrainSinceMs(lastSmsSyncMs: Any?, nowMs: Long = System.currentTimeMillis()): Long {
    val floorMs = nowMs - 30 * DAY_MS
    val last = jsFinite(lastSmsSyncMs)
    if (last == null || last <= 0.0 || last > nowMs.toDouble()) return floorMs
    return maxOf(last - 60_000.0, floorMs.toDouble()).toLong()
}

fun sanitizeHomeBannerDismissedForPeriod(raw: Any?): String? {
    val s = jsString(raw) ?: return null
    return trimJs(s).take(40)
}

fun sanitizeBillRemindersOptIn(raw: Any?): Boolean? = raw as? Boolean

data class IdTx(val id: Long)

fun nextFallbackIdBase(transactions: List<IdTx>, nowMs: Long = System.currentTimeMillis()): Long {
    var maxExistingId = 0L
    for (tx in transactions) {
        if (tx.id in 0L..MAX_JS_SAFE_LONG && tx.id > maxExistingId) maxExistingId = tx.id
    }
    return maxOf(nowMs, maxExistingId + 1)
}

fun sanitizeCategoryLimits(raw: Any?): Map<String, Long>? {
    if (!isObj(raw) || isArr(raw)) return null
    val clean = LinkedHashMap<String, Long>()
    for ((k, v) in raw as Map<*, *>) {
        val n = jsFinite(v)
        if (k is String && n != null && n > 0.0) clean[k] = jsRound(n)
    }
    return clean
}

// ---- Home layout ----

val HOME_SECTION_IDS: List<String> = listOf(
    "hero", "safeToSpend", "reviewBanner", "shortcuts",
    "budgets", "bankAccounts", "recent", "activity",
)
val HOME_LOCKED_SECTION_IDS: List<String> = listOf("hero", "recent")
val HOME_SECTION_LABELS: Map<String, String> = linkedMapOf(
    "hero" to "Budget summary",
    "safeToSpend" to "Safe to spend",
    "reviewBanner" to "Needs review",
    "shortcuts" to "Shortcuts",
    "budgets" to "Budgets",
    "bankAccounts" to "Bank accounts",
    "recent" to "Recent activity",
    "activity" to "Activity",
)

private val HOME_SECTION_ID_SET: Set<String> = HOME_SECTION_IDS.toSet()
private val HOME_LOCKED_SET: Set<String> = HOME_LOCKED_SECTION_IDS.toSet()

data class HomeLayout(val order: List<String>, val hidden: List<String>)

fun sanitizeHomeLayout(orderRaw: Any?, hiddenRaw: Any?): HomeLayout {
    val order = mutableListOf<String>()
    val seenOrder = mutableSetOf<String>()
    asArr(orderRaw)?.forEach { value ->
        val s = jsString(value) ?: return@forEach
        val id = trimJs(s)
        if (id !in HOME_SECTION_ID_SET || id in seenOrder) return@forEach
        seenOrder.add(id)
        order.add(id)
    }
    for (id in HOME_SECTION_IDS) if (id !in seenOrder) order.add(id)
    val heroIndex = order.indexOf(HOME_SECTION_IDS[0])
    if (heroIndex > 0) {
        order.removeAt(heroIndex)
        order.add(0, HOME_SECTION_IDS[0])
    }

    val hidden = mutableListOf<String>()
    val seenHidden = mutableSetOf<String>()
    asArr(hiddenRaw)?.forEach { value ->
        val s = jsString(value) ?: return@forEach
        val id = trimJs(s)
        if (id !in HOME_SECTION_ID_SET || id in HOME_LOCKED_SET || id in seenHidden) return@forEach
        seenHidden.add(id)
        hidden.add(id)
    }
    return HomeLayout(order, hidden)
}

private fun isDefaultHomeLayout(order: List<String>, hidden: List<String>): Boolean =
    order.size == HOME_SECTION_IDS.size &&
        HOME_SECTION_IDS.indices.all { order[it] == HOME_SECTION_IDS[it] } &&
        hidden.isEmpty()

// ---- Insight dismissals ----

private const val INSIGHT_DISMISSAL_KEY_MAX_LENGTH = 120
private const val INSIGHT_DISMISSALS_MAX_ENTRIES = 200

fun sanitizeInsightDismissals(raw: Any?): Map<String, Long> {
    if (!isObj(raw) || isArr(raw)) return emptyMap()
    val valid = mutableListOf<Pair<String, Long>>()
    for ((k, v) in raw as Map<*, *>) {
        val key = k as? String ?: continue
        if (key.length < 1 || key.length > INSIGHT_DISMISSAL_KEY_MAX_LENGTH) continue
        if (hasInsightKeyControlChar(key)) continue
        val n = jsSafeInteger(v) ?: continue
        if (n < 0L) continue
        valid.add(key to n)
    }
    valid.sortWith(
        compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first },
    )
    val out = LinkedHashMap<String, Long>()
    for ((key, value) in valid.take(INSIGHT_DISMISSALS_MAX_ENTRIES)) out[key] = value
    return out
}

/**
 * Severity is a bucket, not a raw float: negative/NaN/Infinity clamp to 0 and
 * fractions truncate toward zero. The suffix is a Long, so severities beyond
 * the safe-integer range saturate at [Long.MAX_VALUE] (JS would print the
 * full double); intended buckets are far below that limit.
 */
fun insightDismissalKey(kind: String, id: String, severity: Double): String {
    val cleanSeverity = if (severity.isFinite()) maxOf(0.0, jsTrunc(severity)) else 0.0
    return "$kind:$id:${jsRound(cleanSeverity)}"
}

fun isInsightDismissed(dismissals: Any?, key: Any?): Boolean {
    if (!isObj(dismissals) || isArr(dismissals)) return false
    val k = jsString(key) ?: return false
    if (k.isEmpty()) return false
    val map = dismissals as Map<*, *>
    if (!map.containsKey(k)) return false
    val v = jsSafeInteger(map[k]) ?: return false
    return v >= 0L
}

// ---- Row sanitizers ----

// Typed rows produced by buildBackupPayload must re-sanitize on the restore
// side (idempotent round-trip), so each sanitizer accepts both its raw
// JS-shaped map input and its own typed output.

private fun goalAsMap(g: GoalRow): Map<String, Any?> = linkedMapOf(
    "id" to g.id, "name" to g.name, "targetPaise" to g.targetPaise,
    "targetDateMs" to g.targetDateMs, "createdAtMs" to g.createdAtMs,
    "linkedTxIds" to g.linkedTxIds, "active" to g.active,
)

private fun challengeAsMap(c: ChallengeRow): Map<String, Any?> = linkedMapOf(
    "id" to c.id, "name" to c.name, "dailyLimitPaise" to c.dailyLimitPaise,
    "graceDaysAllowed" to c.graceDaysAllowed, "startMs" to c.startMs,
    "endMs" to c.endMs, "createdAtMs" to c.createdAtMs, "active" to c.active,
)

private fun budgetAsMap(b: BudgetRow): Map<String, Any?> = linkedMapOf(
    "id" to b.id, "category" to b.category, "kind" to b.kind.wire,
    "basePaise" to b.basePaise, "rolloverEnabled" to b.rolloverEnabled,
    "cycleStartDay" to b.cycleStartDay, "createdAtMs" to b.createdAtMs,
    "active" to b.active,
)

private fun accountAsMap(a: AccountRow): Map<String, Any?> = linkedMapOf(
    "key" to a.key, "type" to a.type.wire, "inferred" to a.inferred,
    "creditLimitPaise" to a.creditLimitPaise, "statementDay" to a.statementDay,
    "createdAtMs" to a.createdAtMs, "active" to a.active,
)

private fun trackedBillAsMap(b: TrackedBill): Map<String, Any?> = linkedMapOf<String, Any?>(
    "id" to b.id, "merchant" to b.merchant, "amountPaise" to b.amountPaise,
    "cadence" to b.cadence.wire, "nextDueMs" to b.nextDueMs,
).apply {
    if (b.anchorMs != null) put("anchorMs", b.anchorMs)
    put("lastPaidMs", b.lastPaidMs)
    put("paymentsMade", b.paymentsMade)
    put("totalPayments", b.totalPayments)
    put("fundingAccountKey", b.fundingAccountKey)
    put("active", b.active)
    put("note", b.note)
}

private fun storedRuleAsMap(r: StoredRule): Map<String, Any?> {
    val rule = r.rule
    val m = LinkedHashMap<String, Any?>()
    m["id"] = rule.id
    m["name"] = rule.name
    m["enabled"] = rule.enabled
    m["priority"] = rule.priority
    if (rule.system != null) m["system"] = rule.system
    m["createdAtMs"] = rule.createdAtMs
    m["conditions"] = rule.conditions.map { c ->
        val connector = c.connector
        linkedMapOf<String, Any?>("field" to c.field.wire, "op" to c.op, "value" to c.value).apply {
            if (connector != null) put("connector", connector.wire)
        }
    }
    m["actions"] = rule.actions.map { a ->
        linkedMapOf<String, Any?>("type" to a.type.wire).apply {
            if (a.value != null) put("value", a.value)
        }
    }
    m["usageCount"] = r.usageCount
    return m
}

data class GoalRow(
    val id: String,
    val name: String,
    val targetPaise: Long,
    val targetDateMs: Long?,
    val createdAtMs: Long,
    val linkedTxIds: List<String>,
    val active: Boolean,
)

fun sanitizeGoals(raw: Any?): List<GoalRow> {
    val arr = asArr(raw) ?: return emptyList()
    val seenIds = mutableSetOf<String>()
    val seenTxIds = mutableSetOf<String>()
    val out = mutableListOf<GoalRow>()
    for (item in arr) {
        if (out.size >= 50) break
        val g = (if (item is GoalRow) goalAsMap(item) else null) ?: asObj(item) ?: continue
        val id = trimJs(jsString(g["id"]) ?: "")
        if (id.isEmpty() || id.length > 80 || id in seenIds) continue
        val name = trimJs(jsString(g["name"]) ?: "")
        if (name.isEmpty() || name.length > 60) continue
        val target = jsSafeInteger(g["targetPaise"]) ?: continue
        if (target <= 0L) continue
        seenIds.add(id)
        val linkedTxIds = mutableListOf<String>()
        for (v in asArr(g["linkedTxIds"]) ?: emptyList<Any?>()) {
            val s = jsString(v) ?: continue
            val txId = trimJs(s)
            if (txId.isEmpty() || txId in linkedTxIds || txId in seenTxIds) continue
            linkedTxIds.add(txId)
            seenTxIds.add(txId)
            if (linkedTxIds.size >= 500) break
        }
        val targetDate = jsFinite(g["targetDateMs"])
        val createdAt = jsFinite(g["createdAtMs"])
        out.add(
            GoalRow(
                id = id,
                name = name,
                targetPaise = target,
                targetDateMs = targetDate?.let { jsRound(it) },
                createdAtMs = createdAt?.let { jsRound(it) } ?: 0L,
                linkedTxIds = linkedTxIds,
                active = jsBool(g["active"]) ?: true,
            ),
        )
    }
    return out
}

data class ChallengeRow(
    val id: String,
    val name: String,
    val dailyLimitPaise: Long,
    val graceDaysAllowed: Long,
    val startMs: Long,
    val endMs: Long,
    val createdAtMs: Long,
    val active: Boolean,
)

fun sanitizeChallenges(raw: Any?): List<ChallengeRow> {
    val arr = asArr(raw) ?: return emptyList()
    val seenIds = mutableSetOf<String>()
    val out = mutableListOf<ChallengeRow>()
    for (item in arr) {
        if (out.size >= 20) break
        val c = (if (item is ChallengeRow) challengeAsMap(item) else null) ?: asObj(item) ?: continue
        val id = trimJs(jsString(c["id"]) ?: "")
        if (id.isEmpty() || id.length > 80 || id in seenIds) continue
        val name = trimJs(jsString(c["name"]) ?: "")
        if (name.isEmpty() || name.length > 60) continue
        val dailyLimit = jsSafeInteger(c["dailyLimitPaise"]) ?: continue
        if (dailyLimit <= 0L) continue
        val graceRaw = jsSafeInteger(c["graceDaysAllowed"]) ?: continue
        if (graceRaw < 0L || graceRaw > 30L) continue
        val startRaw = jsFinite(c["startMs"]) ?: continue
        val endRaw = jsFinite(c["endMs"]) ?: continue
        if (endRaw < startRaw || endRaw - startRaw > 366.0 * DAY_MS) continue
        seenIds.add(id)
        val startMs = jsRound(startRaw)
        val endMs = jsRound(endRaw)
        val totalDays = (endMs - startMs) / DAY_MS + 1
        val createdAt = jsFinite(c["createdAtMs"])
        out.add(
            ChallengeRow(
                id = id,
                name = name,
                dailyLimitPaise = dailyLimit,
                graceDaysAllowed = minOf(graceRaw, totalDays),
                startMs = startMs,
                endMs = endMs,
                createdAtMs = createdAt?.let { jsRound(it) } ?: 0L,
                active = jsBool(c["active"]) ?: true,
            ),
        )
    }
    return out
}

enum class BudgetKind(val wire: String) {
    LIMIT("LIMIT"), EXPECTED("EXPECTED"), TARGET("TARGET");

    companion object {
        fun fromWire(s: String?): BudgetKind? = entries.firstOrNull { it.wire == s }
    }
}

data class BudgetRow(
    val id: String,
    val category: String,
    val kind: BudgetKind,
    val basePaise: Long,
    val rolloverEnabled: Boolean,
    val cycleStartDay: Long,
    val createdAtMs: Long,
    val active: Boolean,
)

fun sanitizeBudgets(raw: Any?): List<BudgetRow> {
    val arr = asArr(raw) ?: return emptyList()
    val seenIds = mutableSetOf<String>()
    val byCategory = LinkedHashMap<String, BudgetRow>()
    for (item in arr) {
        val b = (if (item is BudgetRow) budgetAsMap(item) else null) ?: asObj(item) ?: continue
        val id = trimJs(jsString(b["id"]) ?: "")
        if (id.isEmpty() || id.length > 80 || id in seenIds) continue
        val category = trimJs(jsString(b["category"]) ?: "")
        if (category.isEmpty() || category.length > 60) continue
        val kind = BudgetKind.fromWire(jsString(b["kind"])) ?: continue
        val base = jsSafeInteger(b["basePaise"]) ?: continue
        if (base <= 0L) continue
        seenIds.add(id)
        val cycle = jsSafeInteger(b["cycleStartDay"])
        val createdAt = jsFinite(b["createdAtMs"])
        val row = BudgetRow(
            id = id,
            category = category,
            kind = kind,
            basePaise = base,
            rolloverEnabled = kind == BudgetKind.LIMIT && jsBool(b["rolloverEnabled"]) == true,
            cycleStartDay = if (cycle != null && cycle in 1L..28L) cycle else 1L,
            createdAtMs = createdAt?.let { jsRound(it) } ?: 0L,
            active = jsBool(b["active"]) ?: true,
        )
        val existing = byCategory[category]
        if (existing == null || row.createdAtMs >= existing.createdAtMs) byCategory[category] = row
    }
    return byCategory.values.take(60)
}

/**
 * Synthesises legacy LIMIT rows when no budgets exist. Map ordering is JS
 * own-property order, so callers must pass an insertion-ordered map
 * ([LinkedHashMap]); the output keeps that order.
 */
fun effectiveBudgets(budgets: List<BudgetRow>, categoryLimitsPaise: Map<String, Any?>): List<BudgetRow> {
    if (budgets.isNotEmpty()) return budgets.toList()
    val out = mutableListOf<BudgetRow>()
    for ((category, value) in categoryLimitsPaise) {
        if (trimJs(category).isEmpty() || category.length > 60) continue
        val n = jsFinite(value) ?: continue
        if (n <= 0.0) continue
        val basePaise = jsRound(n)
        if (basePaise < 0L || basePaise > MAX_JS_SAFE_LONG || basePaise <= 0L) continue
        out.add(
            BudgetRow(
                id = "legacy-$category",
                category = category,
                kind = BudgetKind.LIMIT,
                basePaise = basePaise,
                rolloverEnabled = false,
                cycleStartDay = 1L,
                createdAtMs = 0L,
                active = true,
            ),
        )
    }
    return out
}

fun applyBudgetWriteThrough(
    categoryLimitsPaise: Map<String, Long>,
    prevRow: BudgetRow?,
    nextRow: BudgetRow?,
): Map<String, Long> {
    val next = LinkedHashMap(categoryLimitsPaise)
    val nextWritesLegacy = nextRow != null && nextRow.kind == BudgetKind.LIMIT && nextRow.active
    if (prevRow != null) {
        val sameCategoryLiveLimit =
            nextWritesLegacy && nextRow != null && nextRow.category == prevRow.category
        if (!sameCategoryLiveLimit && next[prevRow.category] == prevRow.basePaise) {
            next.remove(prevRow.category)
        }
    }
    if (nextWritesLegacy && nextRow != null) next[nextRow.category] = nextRow.basePaise
    return next
}

enum class AccountType(val wire: String) {
    BANK("bank"), CARD("card"), LOAN("loan"), WALLET("wallet"), UNKNOWN("unknown");

    companion object {
        fun fromWire(s: String?): AccountType? = entries.firstOrNull { it.wire == s }
    }
}

data class AccountRow(
    val key: String,
    val bankName: String,
    val accountMask: String,
    val type: AccountType,
    val inferred: Boolean,
    val creditLimitPaise: Long?,
    val statementDay: Long?,
    val createdAtMs: Long,
    val active: Boolean,
)

fun sanitizeAccounts(raw: Any?): List<AccountRow> {
    val arr = asArr(raw) ?: return emptyList()
    val seenKeys = mutableSetOf<String>()
    val out = mutableListOf<AccountRow>()
    for (item in arr) {
        if (out.size >= 100) break
        val a = (if (item is AccountRow) accountAsMap(item) else null) ?: asObj(item) ?: continue
        val key = trimJs(jsString(a["key"]) ?: "")
        val parsed = AccountKey.parseAccountKey(key) ?: continue
        if (AccountKey.accountKeyFor(AccountIdentityInput(parsed.bank, parsed.mask)) != key) continue
        if (key in seenKeys) continue
        seenKeys.add(key)
        val creditLimit = jsSafeInteger(a["creditLimitPaise"])
        val statementDay = jsSafeInteger(a["statementDay"])
        val createdAt = jsFinite(a["createdAtMs"])
        out.add(
            AccountRow(
                key = key,
                bankName = parsed.bank,
                accountMask = parsed.mask,
                type = AccountType.fromWire(jsString(a["type"])) ?: AccountType.UNKNOWN,
                inferred = jsBool(a["inferred"]) ?: false,
                creditLimitPaise = if (creditLimit != null && creditLimit > 0L) creditLimit else null,
                statementDay = if (statementDay != null && statementDay in 1L..28L) statementDay else null,
                createdAtMs = if (createdAt != null && createdAt >= 0.0) jsRound(createdAt) else 0L,
                active = jsBool(a["active"]) ?: true,
            ),
        )
    }
    return out
}

data class AccountBackfillHint(val key: String, val bank: String, val mask: String)

fun backfillAccountsFromHints(existing: Any?, hints: Any?): List<AccountRow> {
    val out = sanitizeAccounts(if (isArr(existing)) existing else emptyList<Any?>()).toMutableList()
    val present = out.map { it.key }.toMutableSet()
    val hintArr = asArr(hints) ?: return out
    for (hint in hintArr) {
        if (out.size >= 100) break
        val h = asObj(hint) ?: continue
        val rawKey = jsString(h["key"]) ?: continue
        val key = trimJs(rawKey)
        val parsed = AccountKey.parseAccountKey(key) ?: continue
        if (AccountKey.accountKeyFor(AccountIdentityInput(parsed.bank, parsed.mask)) != key) continue
        if (key in present) continue
        present.add(key)
        out.add(
            AccountRow(
                key = key,
                bankName = parsed.bank,
                accountMask = parsed.mask,
                type = AccountType.UNKNOWN,
                inferred = true,
                creditLimitPaise = null,
                statementDay = null,
                createdAtMs = 0L,
                active = true,
            ),
        )
    }
    return out
}

// ---- Rules ----

const val RULES_MAX_TOTAL: Int = 100
const val RULES_SYSTEM_RESERVED: Int = 10
const val RULES_MAX_USER: Int = RULES_MAX_TOTAL - RULES_SYSTEM_RESERVED

private val TEMPLATE_RULE_IDS: Set<String> =
    (1..RULES_SYSTEM_RESERVED).map { "system-builtin-b$it" }.toSet()

data class StoredRule(val rule: SmartRule, val usageCount: Long)

fun sanitizeRules(raw: Any?): List<StoredRule> {
    val arr = asArr(raw) ?: return emptyList()
    val seenIds = mutableSetOf<String>()
    val out = mutableListOf<StoredRule>()
    var userCount = 0
    var templateCount = 0
    for (item in arr) {
        if (userCount >= RULES_MAX_USER && templateCount >= RULES_SYSTEM_RESERVED) break
        val obj = (if (item is StoredRule) storedRuleAsMap(item) else null) ?: asObj(item) ?: continue
        if (item is List<*>) continue
        val usageCount = obj["usageCount"]
        val candidate = LinkedHashMap<Any?, Any?>()
        for ((k, v) in obj) if (k != "usageCount") candidate[k] = v
        val res = RuleEngine.validateRule(candidate)
        if (res !is ValidateRuleResult.Ok) continue
        val rule = res.rule
        if (rule.id in seenIds) continue
        if (rule.id in TEMPLATE_RULE_IDS) {
            if (templateCount >= RULES_SYSTEM_RESERVED) continue
            templateCount += 1
        } else {
            if (userCount >= RULES_MAX_USER) continue
            userCount += 1
        }
        seenIds.add(rule.id)
        val safeUsage = jsSafeInteger(usageCount)
        out.add(StoredRule(rule, if (safeUsage != null && safeUsage >= 0L) safeUsage else 0L))
    }
    return out
}

data class TwoPassResult<T : RulePastTx<T>>(
    val txs: List<T>,
    val changedCount: Int,
    val blockedCount: Int,
)

/**
 * Shared two-pass apply-to-past transform (storeHelpers.ts:980): system
 * templates enrich first, then user rules evaluate the enriched rows.
 * Delegates matching to [RuleApplyPast.applyRulesToPast] so both passes use
 * the same engine semantics; a row blocked by either pass is restored to its
 * original reference.
 *
 * `isTransferRow` matches the JS helper
 * `category === 'Transfer' || paymentMethod?.trim().toUpperCase() === 'TRANSFER'`.
 * [RulePastTx] has no paymentMethod, so callers supply it through
 * [paymentMethodOf] (default: none); the trim is JS whitespace and the
 * uppercase is `Locale.ROOT`.
 */
fun <T : RulePastTx<T>> applyRulesToPastTwoPass(
    rules: List<SmartRule>,
    txs: List<T>,
    paymentMethodOf: (T) -> String? = { null },
): TwoPassResult<T> {
    val systemRules = rules.filter { it.system == true }
    val userRules = rules.filter { it.system != true }
    fun isTransferRow(tx: T): Boolean =
        tx.category == "Transfer" ||
            trimJs(paymentMethodOf(tx) ?: "").uppercase(Locale.ROOT) == "TRANSFER"

    val out = mutableListOf<T>()
    var changedCount = 0
    var blockedCount = 0

    for (original in txs) {
        if (original.isDeleted == true || original.userEdited == true) {
            out.add(original)
            continue
        }

        val systemPass = RuleApplyPast.applyRulesToPast(systemRules, listOf(original))
        blockedCount += systemPass.blockedCount
        if (systemPass.blockedCount > 0) {
            out.add(original)
            continue
        }

        var enriched = systemPass.txs[0]
        if (isTransferRow(original) && enriched.category != "Transfer") {
            enriched = enriched.withRuleFields("Transfer", enriched.merchant)
        }

        val userPass = RuleApplyPast.applyRulesToPast(userRules, listOf(enriched))
        blockedCount += userPass.blockedCount
        if (userPass.blockedCount > 0) {
            out.add(original)
            continue
        }

        var result = userPass.txs[0]
        if (isTransferRow(original) && result.category != "Transfer") {
            result = result.withRuleFields("Transfer", result.merchant)
        }

        if (result.merchant == original.merchant && result.category == original.category) {
            out.add(original)
        } else {
            out.add(result)
            changedCount += 1
        }
    }

    return TwoPassResult(out, changedCount, blockedCount)
}

// ---- Outcome fields ----

val TX_OUTCOME_KINDS: List<String> = listOf(
    "debit", "credit", "card_bill", "upcoming", "financial_unparsed", "non_financial",
)
private val TX_OUTCOME_KIND_SET: Set<String> = TX_OUTCOME_KINDS.toSet()

fun sanitizeEvidenceSnippet(raw: Any?): String? {
    val s = jsString(raw) ?: return null
    if (hasTxControlChar(s)) return null
    val trimmed = trimJs(s)
    if (trimmed.isEmpty()) return null
    if (codePointLength(trimmed) <= EVIDENCE_SNIPPET_MAX_CODEPOINTS) return trimmed
    val cut = trimEndJs(codePointTake(trimmed, EVIDENCE_SNIPPET_MAX_CODEPOINTS))
    return cut.ifEmpty { null }
}

fun sanitizeOutcomeKind(raw: Any?): String? {
    val s = jsString(raw) ?: return null
    return if (s in TX_OUTCOME_KIND_SET) s else null
}

fun sanitizeTxConfidence(raw: Any?): Double? {
    val n = jsFinite(raw) ?: return null
    return if (n >= 0.0 && n <= 1.0) n else null
}

private fun sanitizeTxCode(raw: Any?): String? = sanitizeEvidenceSnippet(raw)

fun sanitizeReviewReason(raw: Any?): String? = sanitizeTxCode(raw)

fun sanitizeTxGroupId(raw: Any?): String? = sanitizeTxCode(raw)

data class TxOutcome(
    val merchant: String,
    val id: Long? = null,
    val amountPaise: Long? = null,
    val evidenceSnippet: String? = null,
    val outcomeKind: String? = null,
    val confidence: Double? = null,
    val reviewReason: String? = null,
    val groupId: String? = null,
)

fun withSanitizedOutcomeFields(tx: TxOutcome?): TxOutcome? {
    if (tx == null) return null
    return tx.copy(
        evidenceSnippet = sanitizeEvidenceSnippet(tx.evidenceSnippet),
        outcomeKind = sanitizeOutcomeKind(tx.outcomeKind),
        confidence = sanitizeTxConfidence(tx.confidence),
        reviewReason = sanitizeReviewReason(tx.reviewReason),
        groupId = sanitizeTxGroupId(tx.groupId),
    )
}

// ---- Card bills ----

data class CardBillRow(
    val id: Long,
    val sender: String,
    val bankName: String?,
    val accountMask: String?,
    val totalDuePaise: Long?,
    val minDuePaise: Long?,
    val dueMs: Long?,
    val receivedMs: Long,
)

private fun nullableCardBillPaise(raw: Any?): Long? {
    val n = jsSafeInteger(raw) ?: return null
    return if (n >= 0L) n else null
}

private fun nullableCardBillString(raw: Any?): String? {
    val s = jsString(raw) ?: return null
    return if (trimJs(s).isNotEmpty()) s else null
}

fun sanitizeCardBills(raw: Any?): List<CardBillRow> {
    val arr = asArr(raw) ?: return emptyList()
    val out = mutableListOf<CardBillRow>()
    for (item in arr) {
        if (out.size >= 200) break
        val b = asObj(item) ?: continue
        val id = jsSafeInteger(b["id"]) ?: continue
        val sender = nullableCardBillString(b["sender"]) ?: continue
        val receivedRaw = jsFinite(b["receivedMs"]) ?: continue
        val totalDue = nullableCardBillPaise(b["totalDuePaise"])
        val minRaw = nullableCardBillPaise(b["minDuePaise"])
        val minDue = if (totalDue != null && minRaw != null && minRaw > totalDue) null else minRaw
        val due = jsFinite(b["dueMs"])
        out.add(
            CardBillRow(
                id = id,
                sender = sender,
                bankName = nullableCardBillString(b["bankName"]),
                accountMask = nullableCardBillString(b["accountMask"]),
                totalDuePaise = totalDue,
                minDuePaise = minDue,
                dueMs = due?.let { jsRound(it) },
                receivedMs = jsRound(receivedRaw),
            ),
        )
    }
    return out
}

// ---- Tracked bills ----

fun sanitizeTrackedBills(raw: Any?): List<TrackedBill> {
    val arr = asArr(raw) ?: return emptyList()
    val seenIds = mutableSetOf<String>()
    val out = mutableListOf<TrackedBill>()
    for (item in arr) {
        if (out.size >= 200) break
        val b = (if (item is TrackedBill) trackedBillAsMap(item) else null) ?: asObj(item) ?: continue
        val id = trimJs(jsString(b["id"]) ?: "")
        if (id.isEmpty() || id.length > 80 || id in seenIds) continue
        val merchant = trimJs(jsString(b["merchant"]) ?: "")
        if (merchant.isEmpty() || merchant.length > 60) continue
        val amount = jsSafeInteger(b["amountPaise"]) ?: continue
        if (amount <= 0L) continue
        val cadence = BillCadence.fromWire(jsString(b["cadence"])) ?: continue
        val nextDueRaw = jsFinite(b["nextDueMs"]) ?: continue
        if (nextDueRaw <= 0.0) continue
        seenIds.add(id)

        // Documented widening (PORT-GOAL): JS accepts any safe integer; the
        // model is Long, so no value is rejected here.
        val paymentsMadeRaw = jsSafeInteger(b["paymentsMade"])
        val totalRaw = jsSafeInteger(b["totalPayments"])
        val paymentsMade = if (paymentsMadeRaw != null && paymentsMadeRaw >= 0L) paymentsMadeRaw else 0L
        val totalPayments = if (totalRaw != null && totalRaw > 0L) totalRaw else null
        val ended = totalPayments != null && paymentsMade >= totalPayments
        val fundingRaw = trimJs(jsString(b["fundingAccountKey"]) ?: "")
        val noteRaw = trimJs(jsString(b["note"]) ?: "")
        val nextDueRounded = jsRound(nextDueRaw)
        val anchorRaw = jsFinite(b["anchorMs"])
        val validAnchor = if (anchorRaw != null && anchorRaw > 0.0) jsRound(anchorRaw) else null
        val anchorMs: Long? = when {
            validAnchor != null && validAnchor > 0L -> validAnchor
            !b.containsKey("anchorMs") -> nextDueRounded
            else -> null
        }
        val lastPaidRaw = jsFinite(b["lastPaidMs"])
        out.add(
            TrackedBill(
                id = id,
                merchant = merchant,
                amountPaise = amount,
                cadence = cadence,
                nextDueMs = nextDueRounded,
                anchorMs = anchorMs,
                lastPaidMs = if (lastPaidRaw != null && lastPaidRaw > 0.0) jsRound(lastPaidRaw) else null,
                paymentsMade = paymentsMade,
                totalPayments = totalPayments,
                fundingAccountKey = if (fundingRaw.isNotEmpty()) fundingRaw.take(120) else null,
                active = if (ended) false else jsBool(b["active"]) ?: true,
                note = if (noteRaw.isNotEmpty()) noteRaw.take(200) else null,
            ),
        )
    }
    return out
}

// ---- Bill reminder overdue keys ----

// Anchored with matchEntire, not `$`: Java `$` also matches before a trailing
// line terminator while JS `$` (no m flag) is end of input.
private val BILL_REMINDER_DUE_DATE_KEY_RE = Regex("([0-9]{4})-([0-9]{2})-([0-9]{2})")

private fun isValidBillReminderDueDateKey(raw: Any?): Boolean {
    val s = jsString(raw) ?: return false
    val m = BILL_REMINDER_DUE_DATE_KEY_RE.matchEntire(s) ?: return false
    val month = m.groupValues[2].toIntOrNull() ?: return false
    val day = m.groupValues[3].toIntOrNull() ?: return false
    return month in 1..12 && day in 1..31
}

fun billReminderOverdueKey(billKey: Any?, dueDateKey: Any?): String? {
    val raw = jsString(billKey) ?: return null
    if (hasBillControlChar(raw)) return null
    val cleanBillKey = trimJs(raw)
    if (cleanBillKey.isEmpty() || cleanBillKey.length > 120) return null
    if (!isValidBillReminderDueDateKey(dueDateKey)) return null
    return "$cleanBillKey|${dueDateKey as String}"
}

private fun isValidBillReminderOverdueKey(raw: Any?): Boolean {
    val s = jsString(raw) ?: return false
    if (s.length < 1 || s.length > 200) return false
    if (hasBillControlChar(s)) return false
    val sep = s.length - 11
    if (sep < 1 || s[sep] != '|') return false
    val billKey = s.substring(0, sep)
    if (billKey.isEmpty() || trimJs(billKey) != billKey) return false
    return isValidBillReminderDueDateKey(s.substring(sep + 1))
}

fun sanitizeBillReminderOverdueFiredKeys(raw: Any?): List<String> {
    val arr = asArr(raw) ?: return emptyList()
    val seen = mutableSetOf<String>()
    val out = mutableListOf<String>()
    for (item in arr) {
        if (!isValidBillReminderOverdueKey(item)) continue
        val s = item as String
        if (s in seen) continue
        seen.add(s)
        out.add(s)
    }
    return out.takeLast(BILL_REMINDER_OVERDUE_FIRED_KEYS_MAX)
}

fun withBillReminderOverdueFiredKeys(existing: Any?, additions: Any?): List<String> =
    sanitizeBillReminderOverdueFiredKeys(
        sanitizeBillReminderOverdueFiredKeys(existing) + sanitizeBillReminderOverdueFiredKeys(additions),
    )

// ---- Correction helpers over already-ported sanitizers ----

fun isDefaultConsciencePrefs(prefs: ConsciencePrefs): Boolean =
    prefs.burst == DEFAULT_CONSCIENCE_PREFS.burst &&
        prefs.lateNight == DEFAULT_CONSCIENCE_PREFS.lateNight &&
        prefs.weeklySpike == DEFAULT_CONSCIENCE_PREFS.weeklySpike

// ---- Backup snapshot ----

/**
 * Boundary input mirroring the JS `BackupSettingsSnapshot`: optional settings
 * arrive untyped (`Any?`) because they come from persisted JSON and must run
 * through the sanitizers, exactly like the JS `unknown` fields.
 */
data class BackupSettingsInput(
    val monthlyLimitPaise: Long,
    val categoryLimitsPaise: Map<String, Long>,
    val themeMode: ThemeMode,
    val stealth: Boolean,
    val hapticsEnabled: Boolean,
    val numberFormat: Any? = null,
    val dateFormat: Any? = null,
    val merchantCategories: Map<String, String>? = null,
    val customCategories: List<CategoryEntry>? = null,
    val hiddenCategoryIds: List<String>? = null,
    val profileName: Any? = null,
    val lockTimeoutMs: Any? = null,
    val homeBannerDismissedForPeriod: Any? = null,
    val trackedBills: Any? = null,
    val goals: Any? = null,
    val challenges: Any? = null,
    val budgets: Any? = null,
    val accounts: Any? = null,
    val consciencePrefs: Any? = null,
    val insightDismissals: Any? = null,
    val rules: Any? = null,
    val homeSectionOrder: Any? = null,
    val homeHiddenSections: Any? = null,
)

/** Typed patch returned by [extractBackupSettingsPatch]; null = field absent. */
data class BackupSettingsPatch(
    val monthlyLimitPaise: Long,
    val categoryLimitsPaise: Map<String, Long>,
    val themeMode: ThemeMode,
    val stealth: Boolean,
    val hapticsEnabled: Boolean,
    val numberFormat: NumberGrouping? = null,
    val dateFormat: DateFormatPref? = null,
    val merchantCategories: Map<String, String>? = null,
    val customCategories: List<CategoryEntry>? = null,
    val hiddenCategoryIds: List<String>? = null,
    val profileName: String? = null,
    val lockTimeoutMs: Double? = null,
    val homeBannerDismissedForPeriod: String? = null,
    val trackedBills: List<TrackedBill>? = null,
    val goals: List<GoalRow>? = null,
    val challenges: List<ChallengeRow>? = null,
    val budgets: List<BudgetRow>? = null,
    val accounts: List<AccountRow>? = null,
    val consciencePrefs: ConsciencePrefs? = null,
    val insightDismissals: Map<String, Long>? = null,
    val rules: List<StoredRule>? = null,
    val homeSectionOrder: List<String>? = null,
    val homeHiddenSections: List<String>? = null,
)

private fun sanitizeConscienceInput(raw: Any?): ConsciencePrefs = when (raw) {
    is ConsciencePrefs -> sanitizeConsciencePrefs(raw.burst, raw.lateNight, raw.weeklySpike)
    is Map<*, *> -> sanitizeConsciencePrefs(raw as Map<String, Any?>)
    else -> sanitizeConsciencePrefs(null as Map<String, Any?>?)
}

private val ISO_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).withZone(ZoneOffset.UTC)

fun buildBackupPayload(
    snapshot: BackupSettingsInput,
    nowMs: Long = System.currentTimeMillis(),
): Map<String, Any?> = buildBackupPayload(snapshot, emptyList<Any?>(), nowMs) { it }

/**
 * Mirrors the JS payload builder. Map ordering is JS own-property order:
 * callers must pass insertion-ordered maps ([LinkedHashMap]) for
 * [BackupSettingsInput.categoryLimitsPaise] and every nested record, and the
 * returned map is a [LinkedHashMap] in the exact JS key order (byte-identity
 * matters for backup fixtures).
 *
 * Transactions are generic: the payload keeps every field of `T` and only
 * [sanitizeTransaction] rewrites the outcome fields (JS
 * `transactions.map(withSanitizedOutcomeFields)` spreads the whole row).
 */
fun <T> buildBackupPayload(
    snapshot: BackupSettingsInput,
    transactions: List<T>,
    nowMs: Long = System.currentTimeMillis(),
    sanitizeTransaction: (T) -> T = { it },
): Map<String, Any?> {
    val profileName = sanitizeProfileName(snapshot.profileName)
    val lockTimeoutMs = sanitizeLockTimeoutMs(snapshot.lockTimeoutMs)
    val homeBanner = sanitizeHomeBannerDismissedForPeriod(snapshot.homeBannerDismissedForPeriod)
    val cleanBills = sanitizeTrackedBills(snapshot.trackedBills)
    val cleanGoals = sanitizeGoals(snapshot.goals)
    val cleanChallenges = sanitizeChallenges(snapshot.challenges)
    val cleanBudgets = sanitizeBudgets(snapshot.budgets)
    val cleanAccounts = sanitizeAccounts(snapshot.accounts)
    val cleanConscience = sanitizeConscienceInput(snapshot.consciencePrefs)
    val cleanDismissals = sanitizeInsightDismissals(snapshot.insightDismissals)
    val cleanRules = sanitizeRules(snapshot.rules)
    val cleanHome = sanitizeHomeLayout(snapshot.homeSectionOrder, snapshot.homeHiddenSections)
    val cleanNumberFormat = sanitizeNumberFormat(snapshot.numberFormat)
    val cleanDateFormat = sanitizeDateFormat(snapshot.dateFormat)

    val out = LinkedHashMap<String, Any?>()
    out["version"] = 1L
    out["exportedAt"] = ISO_FORMAT.format(Instant.ofEpochMilli(nowMs))
    out["monthlyLimitPaise"] = snapshot.monthlyLimitPaise
    out["categoryLimitsPaise"] = snapshot.categoryLimitsPaise
    out["themeMode"] = snapshot.themeMode.wire
    out["stealth"] = snapshot.stealth
    out["hapticsEnabled"] = snapshot.hapticsEnabled
    snapshot.merchantCategories?.let { out["merchantCategories"] = it }
    if (!snapshot.customCategories.isNullOrEmpty()) out["customCategories"] = snapshot.customCategories
    if (!snapshot.hiddenCategoryIds.isNullOrEmpty()) out["hiddenCategoryIds"] = snapshot.hiddenCategoryIds
    if (!profileName.isNullOrEmpty()) out["profileName"] = profileName
    if (lockTimeoutMs != null && lockTimeoutMs > 0.0) out["lockTimeoutMs"] = lockTimeoutMs
    if (!homeBanner.isNullOrEmpty()) out["homeBannerDismissedForPeriod"] = homeBanner
    if (cleanBills.isNotEmpty()) out["trackedBills"] = cleanBills
    if (cleanGoals.isNotEmpty()) out["goals"] = cleanGoals
    if (cleanChallenges.isNotEmpty()) out["challenges"] = cleanChallenges
    if (cleanBudgets.isNotEmpty()) out["budgets"] = cleanBudgets
    if (cleanAccounts.isNotEmpty()) out["accounts"] = cleanAccounts
    if (!isDefaultConsciencePrefs(cleanConscience)) out["consciencePrefs"] = cleanConscience
    if (cleanDismissals.isNotEmpty()) out["insightDismissals"] = cleanDismissals
    if (cleanRules.isNotEmpty()) out["rules"] = cleanRules
    if (!isDefaultHomeLayout(cleanHome.order, cleanHome.hidden)) {
        out["homeSectionOrder"] = cleanHome.order
        out["homeHiddenSections"] = cleanHome.hidden
    }
    if (cleanNumberFormat != null && cleanNumberFormat != DEFAULT_NUMBER_FORMAT) {
        out["numberFormat"] = numberGroupingWire(cleanNumberFormat)
    }
    if (cleanDateFormat != null && cleanDateFormat != DEFAULT_DATE_FORMAT) {
        out["dateFormat"] = cleanDateFormat.wire
    }
    out["transactions"] = transactions.map(sanitizeTransaction)
    return out
}

private fun sanitizeBackupCustomCategories(raw: Any?): List<CategoryEntry> {
    val arr = asArr(raw) ?: return emptyList()
    val takenIds = CategoryRegistry.BUILTIN_CATEGORIES.map { it.id }.toMutableSet()
    val takenNames = CategoryRegistry.BUILTIN_CATEGORIES.map { trimJs(it.name).lowerRoot() }.toMutableSet()
    val out = mutableListOf<CategoryEntry>()
    for (item in arr) {
        if (out.size >= 200) break
        val e = asObj(item) ?: continue
        if (jsBool(e["system"]) == true) continue
        val name = trimJs(jsString(e["name"]) ?: "")
        if (name.isEmpty() || name.length > 80) continue
        if (name.lowerRoot() in takenNames) continue
        val rawId = trimJs(jsString(e["id"]) ?: "")
        val id = if (rawId.isNotEmpty()) rawId else CategoryRegistry.slugifyCategoryId(name)
        if (id in takenIds) continue
        takenIds.add(id)
        takenNames.add(name.lowerRoot())
        val rawParentId = trimJs(jsString(e["parentId"]) ?: "")
        val sortOrder = jsFinite(e["sortOrder"])
        out.add(
            CategoryEntry(
                id = id,
                name = name,
                parentId = rawParentId.ifEmpty { null },
                system = false,
                hidden = false,
                sortOrder = sortOrder?.let { jsRound(it) } ?: (CategoryRegistry.BUILTIN_CATEGORIES.size + out.size).toLong(),
            ),
        )
    }

    val knownIds = (CategoryRegistry.BUILTIN_CATEGORIES.map { it.id } + out.map { it.id }).toMutableSet()
    val parentById = out.associate { it.id to it.parentId }.toMutableMap()
    for (i in out.indices) {
        val entry = out[i]
        var parentId = entry.parentId
        if (parentId == entry.id || (parentId != null && parentId !in knownIds)) {
            parentId = null
        } else if (parentId != null) {
            val seen = mutableSetOf(entry.id)
            var cursor: String? = parentId
            while (cursor != null) {
                if (cursor in seen) {
                    parentId = null
                    break
                }
                seen.add(cursor)
                cursor = parentById[cursor]
            }
        }
        if (parentId != entry.parentId) {
            out[i] = entry.copy(parentId = parentId)
            parentById[entry.id] = parentId
        }
    }
    return out
}

private fun sanitizeBackupHiddenCategoryIds(raw: Any?): List<String> {
    val arr = asArr(raw) ?: return emptyList()
    val seen = mutableSetOf<String>()
    val out = mutableListOf<String>()
    for (v in arr) {
        val s = jsString(v) ?: continue
        val id = trimJs(s)
        if (id.isEmpty() || id in seen) continue
        seen.add(id)
        out.add(id)
        if (out.size >= 500) break
    }
    return out
}

fun extractBackupSettingsPatch(parsed: Map<String, Any?>, current: BackupSettingsInput): BackupSettingsPatch {
    val monthlyRaw = jsFinite(parsed["monthlyLimitPaise"])
    val monthlyLimitPaise = if (monthlyRaw != null) {
        maxOf(10_000L, jsRound(monthlyRaw))
    } else {
        current.monthlyLimitPaise
    }

    val cleanCategoryLimits = sanitizeCategoryLimits(parsed["categoryLimitsPaise"])
    val categoryLimitsPaise = cleanCategoryLimits ?: current.categoryLimitsPaise

    val cleanNumberFormat = sanitizeNumberFormat(parsed["numberFormat"])
    val cleanDateFormat = sanitizeDateFormat(parsed["dateFormat"])

    val themeMode = sanitizeThemeMode(parsed["themeMode"]) ?: current.themeMode
    val stealth = jsBool(parsed["stealth"]) ?: current.stealth
    val hapticsEnabled = jsBool(parsed["hapticsEnabled"]) ?: current.hapticsEnabled

    var patch = BackupSettingsPatch(
        monthlyLimitPaise = monthlyLimitPaise,
        categoryLimitsPaise = categoryLimitsPaise,
        themeMode = themeMode,
        stealth = stealth,
        hapticsEnabled = hapticsEnabled,
    )
    if (cleanNumberFormat != null) patch = patch.copy(numberFormat = cleanNumberFormat)
    if (cleanDateFormat != null) patch = patch.copy(dateFormat = cleanDateFormat)
    val cleanMap = MerchantCategory.sanitizeMerchantCategoryMap(parsed["merchantCategories"])
    if (cleanMap != null) patch = patch.copy(merchantCategories = cleanMap)
    if (isArr(parsed["customCategories"])) {
        val cleanCustoms = sanitizeBackupCustomCategories(parsed["customCategories"])
        if (cleanCustoms.isNotEmpty()) patch = patch.copy(customCategories = cleanCustoms)
    }
    if (isArr(parsed["hiddenCategoryIds"])) {
        val cleanHidden = sanitizeBackupHiddenCategoryIds(parsed["hiddenCategoryIds"])
        if (cleanHidden.isNotEmpty()) patch = patch.copy(hiddenCategoryIds = cleanHidden)
    }
    val profileName = sanitizeProfileName(parsed["profileName"])
    if (profileName != null) patch = patch.copy(profileName = profileName)
    val lockTimeoutMs = sanitizeLockTimeoutMs(parsed["lockTimeoutMs"])
    if (lockTimeoutMs != null) patch = patch.copy(lockTimeoutMs = lockTimeoutMs)
    val homeBanner = sanitizeHomeBannerDismissedForPeriod(parsed["homeBannerDismissedForPeriod"])
    if (homeBanner != null) patch = patch.copy(homeBannerDismissedForPeriod = homeBanner)
    if (isArr(parsed["trackedBills"])) {
        val cleanBills = sanitizeTrackedBills(parsed["trackedBills"])
        if (cleanBills.isNotEmpty()) patch = patch.copy(trackedBills = cleanBills)
    }
    if (isArr(parsed["goals"])) {
        val cleanGoals = sanitizeGoals(parsed["goals"])
        if (cleanGoals.isNotEmpty()) patch = patch.copy(goals = cleanGoals)
    }
    if (isArr(parsed["challenges"])) {
        val cleanChallenges = sanitizeChallenges(parsed["challenges"])
        if (cleanChallenges.isNotEmpty()) patch = patch.copy(challenges = cleanChallenges)
    }
    if (isArr(parsed["budgets"])) {
        val cleanBudgets = sanitizeBudgets(parsed["budgets"])
        if (cleanBudgets.isNotEmpty()) patch = patch.copy(budgets = cleanBudgets)
    }
    if (isArr(parsed["accounts"])) {
        val cleanAccounts = sanitizeAccounts(parsed["accounts"])
        if (cleanAccounts.isNotEmpty()) patch = patch.copy(accounts = cleanAccounts)
    }
    val conscienceRaw = parsed["consciencePrefs"]
    if (conscienceRaw is ConsciencePrefs || (isObj(conscienceRaw) && !isArr(conscienceRaw))) {
        patch = patch.copy(consciencePrefs = sanitizeConscienceInput(conscienceRaw))
    }
    if (isObj(parsed["insightDismissals"]) && !isArr(parsed["insightDismissals"])) {
        val cleanDismissals = sanitizeInsightDismissals(parsed["insightDismissals"])
        if (cleanDismissals.isNotEmpty()) patch = patch.copy(insightDismissals = cleanDismissals)
    }
    if (isArr(parsed["rules"])) {
        val cleanRules = sanitizeRules(parsed["rules"])
        if (cleanRules.isNotEmpty()) patch = patch.copy(rules = cleanRules)
    }
    if (isArr(parsed["homeSectionOrder"]) || isArr(parsed["homeHiddenSections"])) {
        val cleanHome = sanitizeHomeLayout(parsed["homeSectionOrder"], parsed["homeHiddenSections"])
        patch = patch.copy(homeSectionOrder = cleanHome.order, homeHiddenSections = cleanHome.hidden)
    }
    return patch
}

/** Optional backup string: absent, non-string or empty -> null. */
private fun nullableBackupString(raw: Any?): String? =
    jsString(raw)?.takeIf { it.isNotEmpty() }

/**
 * One backup transaction row -> [StoredTransaction] for a restore.
 *
 * The export shape is [StoredTransaction.toMap] plus the outcome fields.
 * Positive ids are kept so goal `linkedTxIds` stay valid (the table is
 * replaced wholesale). Invalid rows return null and are dropped by the
 * caller, mirroring the JS boundary sanitizers; a row without a content hash
 * becomes the manual-entry placeholder "0", which the unique hash index
 * excludes.
 */
fun storedTransactionFromBackup(raw: Any?): StoredTransaction? {
    val m = asObj(raw) ?: return null
    val amount = jsSafeInteger(m["amountPaise"]) ?: return null
    if (amount <= 0L) return null
    val merchant = trimJs(jsString(m["merchant"]) ?: "")
    if (merchant.isEmpty()) return null
    val timestampMs = jsRound(jsFinite(m["timestampMs"]) ?: return null)
    if (timestampMs < 0L) return null
    val idRaw = jsSafeInteger(m["id"])
    val category = trimJs(jsString(m["category"]) ?: "")
    return StoredTransaction(
        id = if (idRaw != null && idRaw > 0L) idRaw else 0L,
        amountPaise = amount,
        merchant = merchant,
        category = category.ifEmpty { "Other" },
        isIncome = jsBool(m["isIncome"]) ?: false,
        upiRef = nullableBackupString(m["upiRef"]),
        balancePaise = jsSafeInteger(m["balancePaise"]),
        accountMask = nullableBackupString(m["accountMask"]),
        bankName = nullableBackupString(m["bankName"]),
        needsReview = jsBool(m["needsReview"]) ?: false,
        paymentMethod = nullableBackupString(m["paymentMethod"]),
        note = nullableBackupString(m["note"]),
        sender = nullableBackupString(m["sender"]) ?: "",
        timestampMs = timestampMs,
        contentHash = nullableBackupString(m["contentHash"]) ?: "0",
        isDeleted = jsBool(m["isDeleted"]) ?: false,
        evidenceSnippet = nullableBackupString(m["evidenceSnippet"]),
        outcomeKind = nullableBackupString(m["outcomeKind"]),
        confidence = jsFinite(m["confidence"]),
        reviewReason = nullableBackupString(m["reviewReason"]),
        groupId = nullableBackupString(m["groupId"]),
    )
}
